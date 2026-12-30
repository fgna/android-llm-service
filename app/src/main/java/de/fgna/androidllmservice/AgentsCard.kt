package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun AgentsCard(state: NetworkSettingsState, onAppAccess: () -> Unit = {}, tr: Tr) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var settingUp by remember { mutableStateOf(false) }
    if (settingUp) {
        AgentSetupWizard(state, tr) { settingUp = false }
        return
    }
    TabCard(tr("Agenten einrichten", "Agent setup")) {
        SecondaryButton(tr("Agent einrichten", "Set up agent"), Modifier.fillMaxWidth()) { settingUp = true }
        if (context.getSharedPreferences("agent-setup-checkpoint", android.content.Context.MODE_PRIVATE).contains("draft"))
            Hint(tr("Setup-Checkpoint gespeichert. Mit „Agent einrichten“ fortsetzen.", "Setup checkpoint saved. Open Set up agent to resume."))
        Hint(tr("Zugeordnete Agenten stehen direkt unter ihrem Server. Neue manuelle Agenten haben zunächst keinen Server.",
            "Assigned agents appear directly under their server. New manual agents start without a server."))
        AgentEntries(state, state.agents.filter { it.serverId == null }, tr, showAdd = true)
        SecondaryButton(tr("App-Zugriff öffnen", "Open App access"), Modifier.fillMaxWidth(), onClick = onAppAccess)
    }
}

@Composable
internal fun AgentEntries(state: NetworkSettingsState, agents: List<NetworkAgent>, tr: Tr, showAdd: Boolean = false) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NetworkAgent?>(null) }
    var changingId by remember { mutableStateOf<NetworkAgent?>(null) }
    var removing by remember { mutableStateOf<NetworkAgent?>(null) }

    agents.forEachIndexed { index, agent ->
        key(agent.id) {
            val open = state.openAgentId == agent.id
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EntryHeader(open, tr, onClick = { state.openAgentId = if (open) null else agent.id }, options = {
                OptionsMenu(agent.name, tr, options = listOf(
                    Option(tr("Umbenennen", "Rename")) { renaming = agent },
                    Option(tr("Agent-ID ändern", "Change agent ID")) { changingId = agent },
                    Option(tr("Entfernen", "Remove")) { removing = agent },
                ))
            }) {
                val server = state.servers.firstOrNull { it.id == agent.serverId }?.name
                Column {
                    Text(agent.name, style = MaterialTheme.typography.titleMedium)
                    Hint(server?.let { tr("Auf $it", "On $it") } ?: tr("Kein Server gewählt", "No server selected"))
                    Hint(if (agent.enabled) tr("In Apps angeboten", "Offered to apps") else tr("Nicht in Apps angeboten", "Not offered to apps"))
                }
            }
            if (open) AgentDetails(state, agent, tr)
        }
    }
    if (showAdd) SecondaryButton(tr("Agent hinzufügen", "Add agent"), Modifier.fillMaxWidth()) { adding = true }

    fun takenText(name: String, id: String?) =
        if (NetworkServers.isNameFree(name, state.agents.filterNot { it.id == id }.map { it.name })) null
        else tr("Ein anderer Agent heißt schon so.", "Another agent already has this name.")
    if (adding) {
        NameDialog(tr("Neuer Agent", "New agent"), "", NetworkServers.MAX_NAME_LENGTH, { takenText(it, null) }, tr, { adding = false }) {
            adding = false
            state.addAgent(it)
        }
    }
    renaming?.let { agent ->
        NameDialog(tr("Agent umbenennen", "Rename agent"), agent.name, NetworkServers.MAX_NAME_LENGTH, { takenText(it, agent.id) }, tr, { renaming = null }) {
            renaming = null
            state.updateAgent(agent.copy(name = it))
        }
    }
    changingId?.let { agent ->
        NameDialog(tr("Agent-ID auf dem Server", "Agent ID on the server"), agent.model, NetworkServers.MAX_MODEL_LENGTH, {
            if (agent.engine != null && it.trim().equals("auto", true)) tr("Eine exakte Modell-ID ist nötig.", "An explicit model ID is required.") else null
        }, tr, { changingId = null }) {
            changingId = null
            state.updateAgent(agent.copy(model = it))
        }
    }
    removing?.let { agent ->
        DeleteDialog(tr("Agent entfernen?", "Remove agent?"),
            tr("„${agent.name}“ verschwindet auch aus Client-Apps. Der Server bleibt.", "“${agent.name}” also disappears from client apps. The server is kept."),
            tr, { removing = null }) {
            removing = null
            state.removeAgent(agent)
        }
    }
}

@Composable
private fun AgentDetails(state: NetworkSettingsState, agent: NetworkAgent, tr: Tr) {
    val agentState = state.agentState(agent)
    val session = remember(agentState) { LanEndpointSession(state.agentEndpoint(agent), agentState, tr) }
    val scope = rememberCoroutineScope()
    var engineError by remember(agent.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SwitchRow(tr("Agent in Apps anbieten", "Offer agent to apps"), agent.enabled) { state.updateAgent(agent.copy(enabled = it)) }
        Text(agent.engine?.title ?: tr("Manueller Agent", "Manual agent"))
        AgentEngine.entries.forEach { engine ->
            SwitchRow(engine.title, agent.engine == engine) {
                engineError = it && agent.model.equals("auto", true)
                if (!engineError) state.updateAgent(agent.copy(engine = if (it) engine else null))
            }
        }
        if (engineError) Hint(tr("Ändere zuerst die Modell-ID von auto auf eine exakte ID.", "Change the model ID from auto to an explicit ID first."), error = true)
        Hint(agent.model)
        if (agent.engine != null) Hint(tr("Verbindung testen sendet den synthetischen Prompt „Reply with OK.“. Provider-Kosten sind möglich.",
            "Test connection sends the synthetic prompt “Reply with OK.” Provider charges may apply."))
        state.servers.forEach { server ->
            val selected = server.id == agent.serverId
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected, enabled = !session.busy.value, role = Role.RadioButton) { state.updateAgent(agent.copy(serverId = server.id)) },
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Text(tr("${server.name} verwenden", "Use ${server.name}"), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (state.servers.isEmpty()) Hint(tr("Füge zuerst einen Server hinzu.", "Add a server first."))
        Button({ scope.launch { session.runConnectionTest() } }, Modifier.fillMaxWidth(), enabled = session.ready.value && !session.busy.value) {
            Text(tr("Verbindung testen", "Test connection"))
        }
        if (session.status.value.isNotEmpty()) Hint(session.status.value, error = session.failed.value)
        if (!session.failed.value) capabilityText(agentState.discovery.value, tr)?.let { Hint(it, error = agentState.discovery.value is CapabilityDiscovery.Failed) }
    }
}

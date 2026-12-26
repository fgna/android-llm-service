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
internal fun AgentsCard(state: NetworkSettingsState, tr: Tr) = TabCard(tr("Deine Agenten", "Your agents")) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NetworkAgent?>(null) }
    var changingId by remember { mutableStateOf<NetworkAgent?>(null) }
    var removing by remember { mutableStateOf<NetworkAgent?>(null) }

    state.agents.forEachIndexed { index, agent ->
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
                }
            }
            if (open) AgentDetails(state, agent, tr)
        }
    }
    SecondaryButton(tr("Agent hinzufügen", "Add agent"), Modifier.fillMaxWidth()) { adding = true }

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
        NameDialog(tr("Agent-ID auf dem Server", "Agent ID on the server"), agent.model, NetworkServers.MAX_MODEL_LENGTH, { null }, tr, { changingId = null }) {
            changingId = null
            state.updateAgent(agent.copy(model = it))
        }
    }
    removing?.let { agent ->
        DeleteDialog(tr("Agent entfernen?", "Remove agent?"),
            tr("„${agent.name}“ verschwindet auch aus LocalChat. Der Server bleibt.", "“${agent.name}” also disappears from LocalChat. The server is kept."),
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        state.servers.forEach { server ->
            val selected = server.id == agent.serverId
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected, enabled = !session.busy.value, role = Role.RadioButton) { state.updateAgent(agent.copy(serverId = server.id)) },
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Text(server.name, style = MaterialTheme.typography.bodyLarge)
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

package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import de.fgna.androidllmservice.ui.LlmSectionLabel
import kotlinx.coroutines.launch

@Composable
internal fun AgentsCard(state: NetworkSettingsState, tr: Tr) = TabCard {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NetworkAgent?>(null) }
    var changingId by remember { mutableStateOf<NetworkAgent?>(null) }
    var removing by remember { mutableStateOf<NetworkAgent?>(null) }

    LlmSectionLabel(tr("Agenten", "Agents"))
    Hint(tr("Jeder Agent läuft auf einem deiner Server aus dem Tab „Remote“ und erscheint in LocalChat als eigenes Profil. Unterstützt werden Agenten mit Pydantic AI.",
        "Each agent runs on one of your servers from the Remote tab and appears in LocalChat as its own profile. Pydantic AI agents are supported."))
    state.agents.forEach { agent ->
        key(agent.id) {
            val open = state.openAgentId == agent.id
            EntryHeader(open, tr, onClick = { state.openAgentId = if (open) null else agent.id }) {
                val server = state.servers.firstOrNull { it.id == agent.serverId }?.name ?: tr("kein Server gewählt", "no server selected")
                Column {
                    Text(agent.name, style = MaterialTheme.typography.titleMedium)
                    Hint("Pydantic AI · $server")
                }
            }
            if (open) {
                AgentDetails(state, agent, tr, onRename = { renaming = agent }, onChangeId = { changingId = agent }, onRemove = { removing = agent })
            }
        }
    }
    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { adding = true }) { Text(tr("Agent hinzufügen", "Add agent")) }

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
            tr("„${agent.name}“ verschwindet aus dieser App und aus LocalChat. Der Server und seine Zugangsdaten bleiben erhalten.",
                "“${agent.name}” disappears from this app and from LocalChat. The server and its credentials are kept."),
            tr, { removing = null }) {
            removing = null
            state.removeAgent(agent)
        }
    }
}

@Composable
private fun AgentDetails(state: NetworkSettingsState, agent: NetworkAgent, tr: Tr, onRename: () -> Unit, onChangeId: () -> Unit, onRemove: () -> Unit) {
    val agentState = state.agentState(agent)
    val session = remember(agentState) { LanEndpointSession(state.agentEndpoint(agent), agentState, tr) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Läuft auf", "Runs on"))
        state.servers.forEach { server ->
            val selected = server.id == agent.serverId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected, enabled = !session.busy.value, role = Role.RadioButton) { state.updateAgent(agent.copy(serverId = server.id)) }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                ServerSummary(state, server, tr)
            }
        }
        if (state.servers.isEmpty()) Hint(tr("Noch kein Server vorhanden. Lege ihn im Tab „Remote“ an.", "No server yet. Add it on the Remote tab."))
        Hint(tr("Agent-ID", "Agent ID") + ": " + agent.model)
        Button(enabled = session.ready.value && !session.busy.value, onClick = { scope.launch { session.runConnectionTest() } }) {
            Text(tr("Verbindung testen", "Test connection"))
        }
        if (session.status.value.isNotBlank()) Text(session.status.value)
        AgentCapabilities(agentState, tr)
        FlowRow {
            TextButton(onClick = onRename) { Text(tr("Umbenennen", "Rename")) }
            TextButton(onClick = onChangeId) { Text(tr("Agent-ID ändern", "Change agent ID")) }
            TextButton(onClick = onRemove) { Text(tr("Entfernen", "Remove")) }
        }
    }
}

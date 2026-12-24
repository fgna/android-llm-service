package de.fgna.androidllmservice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmSectionLabel
import kotlinx.coroutines.launch

/** Servers, the agent's choice and unsaved form drafts; drafts survive switching tabs but are never stored. */
internal class NetworkSettingsState(private val catalog: ServerCatalog) {
    var servers by mutableStateOf(catalog.servers()); private set
    var agentServerId by mutableStateOf(catalog.agentServerId()); private set
    var openId by mutableStateOf(servers.firstOrNull()?.id)
    private val drafts = HashMap<String, LanProviderState>()
    private var agentDraft: Pair<Any, LanProviderState>? = null

    /** Read wherever saved settings are shown, so that saving updates them. */
    private var revision by mutableIntStateOf(0)

    fun endpoint(server: NetworkServer): LanEndpointProvider {
        revision
        return catalog.endpoint(server.id)
    }
    fun saved() { revision++ }
    fun draft(server: NetworkServer) = drafts.getOrPut(server.id) {
        LanProviderState.forProvider(endpoint(server)).apply { if (model.value.isBlank()) model.value = "auto" }
    }
    fun agent() = catalog.agent()

    /** Starts over when the agent moves to another server or that server is changed. */
    fun agentState(): LanProviderState {
        revision
        val agent = catalog.agent()
        val key = listOf(agentServerId, agent.savedBaseUrl(), agent.savedFingerprint(), agent.profile().ready)
        agentDraft?.let { (known, state) -> if (known == key) return state }
        return LanProviderState.forProvider(agent).also { agentDraft = key to it }
    }

    fun add(name: String) {
        openId = catalog.add(name).id
        refresh()
    }

    fun rename(server: NetworkServer, name: String) {
        catalog.rename(server.id, name)
        refresh()
    }

    fun setOffered(server: NetworkServer, offered: Boolean) {
        catalog.setOffered(server.id, offered)
        refresh()
    }

    fun remove(server: NetworkServer) {
        catalog.remove(server.id)
        drafts.remove(server.id)
        refresh()
        if (openId == server.id) openId = null
    }

    fun setAgentServer(server: NetworkServer) {
        catalog.setAgentServer(server.id)
        refresh()
    }

    private fun refresh() {
        servers = catalog.servers()
        agentServerId = catalog.agentServerId()
    }
}

@Composable
internal fun ServersCard(state: NetworkSettingsState, tr: Tr) = TabCard {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NetworkServer?>(null) }
    var removing by remember { mutableStateOf<NetworkServer?>(null) }

    LlmSectionLabel(tr("Eigene Server", "Your servers"))
    Hint(tr("Ein Server ist ein Rechner, der Anfragen beantwortet. Ein Agent ist ein KI-Werkzeug, das auf einem Server läuft; ihn richtest du im Tab „Agents“ ein.",
        "A server is a machine that answers requests. An agent is an AI tool that runs on a server; set it up on the Agents tab."))
    state.servers.forEach { server ->
        key(server.id) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val open = state.openId == server.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { state.openId = if (open) null else server.id }
                    .semantics { stateDescription = if (open) tr("Geöffnet", "Expanded") else tr("Geschlossen", "Collapsed") }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ServerSummary(state, server, tr, Modifier.weight(1f))
                Text(if (open) "−" else "+", style = MaterialTheme.typography.titleMedium)
            }
            if (open) ServerDetails(state, server, tr, onRename = { renaming = server }, onRemove = { removing = server })
        }
    }
    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { adding = true }) { Text(tr("Server hinzufügen", "Add server")) }

    fun takenText(name: String, id: String?) =
        if (NetworkServers.isNameFree(name, id, state.servers)) null else tr("Ein anderer Server heißt schon so.", "Another server already has this name.")
    if (adding) {
        NameDialog(tr("Neuer Server", "New server"), "", NetworkServers.MAX_NAME_LENGTH, { takenText(it, null) }, tr, { adding = false }) {
            adding = false
            state.add(it)
        }
    }
    renaming?.let { server ->
        NameDialog(tr("Server umbenennen", "Rename server"), server.name, NetworkServers.MAX_NAME_LENGTH, { takenText(it, server.id) }, tr, { renaming = null }) {
            renaming = null
            state.rename(server, it)
        }
    }
    removing?.let { server ->
        DeleteDialog(tr("Server entfernen?", "Remove server?"),
            tr("Adresse, Token und Zertifikat von „${server.name}“ werden von diesem Gerät gelöscht. Der Server selbst bleibt unverändert.",
                "Address, token and certificate of “${server.name}” will be deleted from this device. The server itself is not changed."),
            tr, { removing = null }) {
            removing = null
            state.remove(server)
        }
    }
}

@Composable
private fun ServerSummary(state: NetworkSettingsState, server: NetworkServer, tr: Tr, modifier: Modifier = Modifier) {
    val endpoint = state.endpoint(server)
    Column(modifier) {
        Text(server.name, style = MaterialTheme.typography.titleMedium)
        Hint(if (endpoint.profile().ready) endpoint.savedBaseUrl().removePrefix("https://") else tr("Noch nicht eingerichtet", "Not set up yet"))
    }
}

@Composable
private fun ServerDetails(state: NetworkSettingsState, server: NetworkServer, tr: Tr, onRename: () -> Unit, onRemove: () -> Unit) {
    val usedByAgent = state.agentServerId == server.id
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LanSettings(state.endpoint(server), state.draft(server), tr, onSaved = state::saved)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(server.offered, role = Role.Switch) { state.setOffered(server, it) }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Apps als Modell anbieten", "Offer to apps as a model"), modifier = Modifier.weight(1f))
            Switch(checked = server.offered, onCheckedChange = null)
        }
        Row {
            TextButton(onClick = onRename) { Text(tr("Umbenennen", "Rename")) }
            TextButton(enabled = !usedByAgent, onClick = onRemove) { Text(tr("Entfernen", "Remove")) }
        }
        if (usedByAgent) {
            Hint(tr("Der Agent nutzt diesen Server. Wähle im Tab „Agents“ zuerst einen anderen, um ihn zu entfernen.",
                "The agent uses this server. To remove it, first choose another one on the Agents tab."))
        }
    }
}

@Composable
internal fun AgentCard(state: NetworkSettingsState, tr: Tr) = TabCard {
    val agentState = state.agentState()
    val session = remember(agentState) { LanEndpointSession(state.agent(), agentState, tr) }
    val scope = rememberCoroutineScope()

    LlmSectionLabel("Pydantic AI")
    Hint(tr("Auf welchem Server läuft der Agent-Dienst? Adresse und Token gibst du im Tab „Remote“ ein.",
        "Which server runs the agent service? Enter its address and token on the Remote tab."))
    state.servers.forEach { server ->
        val selected = server.id == state.agentServerId
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(selected, enabled = !session.busy.value, role = Role.RadioButton) { state.setAgentServer(server) }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            ServerSummary(state, server, tr)
        }
    }
    if (state.servers.isEmpty()) Text(tr("Noch kein Server vorhanden.", "No server yet."))
    Button(enabled = session.ready.value && !session.busy.value, onClick = { scope.launch { session.runConnectionTest() } }) {
        Text(tr("Verbindung testen", "Test connection"))
    }
    if (session.status.value.isNotBlank()) Text(session.status.value)
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

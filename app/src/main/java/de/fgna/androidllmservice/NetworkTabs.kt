package de.fgna.androidllmservice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmSectionLabel

/** Servers, agents and unsaved form drafts; drafts survive switching tabs but are never stored. */
internal class NetworkSettingsState(private val catalog: ServerCatalog) {
    var servers by mutableStateOf(catalog.servers()); private set
    var agents by mutableStateOf(catalog.agents()); private set
    var openId by mutableStateOf(servers.firstOrNull()?.id)
    var openAgentId by mutableStateOf(agents.firstOrNull()?.id)
    private val drafts = HashMap<String, LanProviderState>()
    private val agentStates = HashMap<String, Pair<Any, LanProviderState>>()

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

    fun agentEndpoint(agent: NetworkAgent) = catalog.agentEndpoint(agent.id)

    /** Starts over when the agent or its server is changed. */
    fun agentState(agent: NetworkAgent): LanProviderState {
        revision
        val endpoint = agentEndpoint(agent)
        val key = listOf(agent.serverId, agent.model, endpoint.savedBaseUrl(), endpoint.savedFingerprint(), endpoint.profile().ready)
        agentStates[agent.id]?.let { (known, state) -> if (known == key) return state }
        return LanProviderState.forProvider(endpoint).also { agentStates[agent.id] = key to it }
    }

    fun addAgent(name: String) {
        openAgentId = catalog.addAgent(name).id
        refresh()
    }

    fun updateAgent(agent: NetworkAgent) {
        catalog.updateAgent(agent)
        refresh()
    }

    fun removeAgent(agent: NetworkAgent) {
        catalog.removeAgent(agent.id)
        agentStates.remove(agent.id)
        refresh()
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

    private fun refresh() {
        servers = catalog.servers()
        agents = catalog.agents()
    }
}

@Composable
internal fun ServersCard(state: NetworkSettingsState, tr: Tr) = TabCard {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NetworkServer?>(null) }
    var removing by remember { mutableStateOf<NetworkServer?>(null) }

    LlmSectionLabel(tr("Eigene Server", "Your servers"))
    Hint(tr("Ein Server ist ein Rechner, der Anfragen beantwortet. Ein Agent ist ein KI-Werkzeug, das auf einem Server läuft; Agenten richtest du im Tab „Agents“ ein.",
        "A server is a machine that answers requests. An agent is an AI tool that runs on a server; set up agents on the Agents tab."))
    state.servers.forEach { server ->
        key(server.id) {
            val open = state.openId == server.id
            EntryHeader(open, tr, onClick = { state.openId = if (open) null else server.id }) { ServerSummary(state, server, tr) }
            if (open) ServerDetails(state, server, tr, onRename = { renaming = server }, onRemove = { removing = server })
        }
    }
    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { adding = true }) { Text(tr("Server hinzufügen", "Add server")) }

    fun takenText(name: String, id: String?) =
        if (NetworkServers.isNameFree(name, state.servers.filterNot { it.id == id }.map { it.name })) null else tr("Ein anderer Server heißt schon so.", "Another server already has this name.")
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
internal fun ServerSummary(state: NetworkSettingsState, server: NetworkServer, tr: Tr) {
    val endpoint = state.endpoint(server)
    Column {
        Text(server.name, style = MaterialTheme.typography.titleMedium)
        Hint(if (endpoint.profile().ready) endpoint.savedBaseUrl().removePrefix("https://") else tr("Noch nicht eingerichtet", "Not set up yet"))
    }
}

@Composable
private fun ServerDetails(state: NetworkSettingsState, server: NetworkServer, tr: Tr, onRename: () -> Unit, onRemove: () -> Unit) {
    val agents = state.agents.filter { it.serverId == server.id }.joinToString { it.name }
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
            TextButton(enabled = agents.isEmpty(), onClick = onRemove) { Text(tr("Entfernen", "Remove")) }
        }
        if (agents.isNotEmpty()) {
            Hint(tr("Wird genutzt von: $agents. Wähle dort im Tab „Agents“ zuerst einen anderen Server, um ihn zu entfernen.",
                "Used by: $agents. To remove it, first choose another server there on the Agents tab."))
        }
    }
}

@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** A row that opens and closes the details below it. */
@Composable
internal fun EntryHeader(open: Boolean, tr: Tr, onClick: () -> Unit, summary: @Composable () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = if (open) tr("Geöffnet", "Expanded") else tr("Geschlossen", "Collapsed") }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { summary() }
        Text(if (open) "−" else "+", style = MaterialTheme.typography.titleMedium)
    }
}

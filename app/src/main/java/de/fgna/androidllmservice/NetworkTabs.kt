package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Servers, agents and unsaved form drafts; drafts survive switching tabs but are never stored. */
internal class NetworkSettingsState(private val catalog: ServerCatalog) {
    var servers by mutableStateOf(catalog.servers()); private set
    var agents by mutableStateOf(catalog.agents()); private set
    /** Only what still has to be set up is open at the start. */
    var openId by mutableStateOf(servers.singleOrNull()?.id?.takeUnless { catalog.endpoint(it).profile().ready })
    var openAgentId by mutableStateOf(agents.singleOrNull()?.takeIf { it.serverId == null }?.id)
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

    fun previewAgent(server: NetworkServer, model: String, engine: AgentEngine) = catalog.previewAgent(server.id, model, engine)

    fun agentEndpoint(agent: NetworkAgent) = catalog.agentEndpoint(agent.id)

    /** Starts over when the agent or its server is changed. */
    fun agentState(agent: NetworkAgent): LanProviderState {
        revision
        val endpoint = agentEndpoint(agent)
        val key = listOf(agent.serverId, agent.model, agent.engine, agent.enabled, endpoint.savedBaseUrl(), endpoint.savedFingerprint(), endpoint.profile().ready)
        agentStates[agent.id]?.let { (known, state) -> if (known == key) return state }
        return LanProviderState.forProvider(endpoint).also { agentStates[agent.id] = key to it }
    }

    fun setupServer(name: String): NetworkServer = catalog.addForSetup(name).also { refresh() }
    fun setupAgent(name: String, server: NetworkServer, model: String, engine: AgentEngine): NetworkAgent =
        catalog.createAgent(name, server.id, model, engine).also { refresh() }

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
internal fun ServersCard(state: NetworkSettingsState, tr: Tr) = TabCard(tr("Serververbindungen", "Server connections")) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NetworkServer?>(null) }
    var removing by remember { mutableStateOf<NetworkServer?>(null) }

    state.servers.forEachIndexed { index, server ->
        key(server.id) {
            val open = state.openId == server.id
            val agents = state.agents.filter { it.serverId == server.id }.joinToString { it.name }
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EntryHeader(open, tr, onClick = { state.openId = if (open) null else server.id }, options = {
                OptionsMenu(server.name, tr, options = listOf(
                    Option(tr("Umbenennen", "Rename")) { renaming = server },
                    Option(if (agents.isEmpty()) tr("Entfernen", "Remove") else tr("Entfernen (genutzt von $agents)", "Remove (used by $agents)"),
                        enabled = agents.isEmpty()) { removing = server },
                ))
            }) { ServerSummary(state, server, tr) }
            if (open) {
                Text(tr("Verbindungseinstellungen", "Connection settings"), style = MaterialTheme.typography.titleSmall)
                LanSettings(state.endpoint(server), state.draft(server), tr, onSaved = state::saved)
                SwitchRow(tr("Modell in Apps anbieten", "Offer model to apps"), server.offered,
                    tr("Die Agenten werden unabhängig davon angeboten.", "Agents are offered independently.")) { state.setOffered(server, it) }
            }
            Column(Modifier.padding(start = 16.dp).testTag("agents-on-${server.id}")) {
                val hosted = state.agents.filter { it.serverId == server.id }
                Text(if (hosted.isEmpty()) tr("Keine gehosteten Agenten", "No hosted agents") else tr("Gehostete Agenten", "Hosted agents"),
                    style = MaterialTheme.typography.titleSmall)
                AgentEntries(state, hosted, tr)
            }
        }
    }
    SecondaryButton(tr("Server hinzufügen", "Add server"), Modifier.fillMaxWidth()) { adding = true }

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
            tr("Die Zugangsdaten von „${server.name}“ werden von diesem Handy gelöscht.", "The credentials of “${server.name}” will be deleted from this phone."),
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
        Hint(tr("Verbindung: ", "Connection: ") +
            if (endpoint.profile().ready) endpoint.savedBaseUrl().removePrefix("https://") else tr("Nicht eingerichtet", "Not set up"))
        val model = endpoint.profile().modelName.ifBlank { tr("nicht eingerichtet", "not set up") }
        Hint(if (server.offered) tr("Modell in Apps: $model", "Model in apps: $model")
            else tr("Modell nicht in Apps angeboten", "Model not offered to apps"))
    }
}

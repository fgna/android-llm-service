package de.fgna.androidllmservice

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** A machine that answers requests. [offered] servers appear to client apps as a profile with the same ID. */
internal data class NetworkServer(val id: String, val name: String, val offered: Boolean = true)

/**
 * An AI tool that runs on a server; clients see it as a profile with the same ID. [model] is the name
 * under which the server offers it. [serverId] is null until the owner has chosen a server.
 */
internal enum class AgentEngine(val id: String, val title: String) {
    CODEX("codex", "Codex"), CLAUDE("claude", "Claude Code"), OPENCODE("opencode", "OpenCode");
    companion object { fun fromId(id: String) = entries.firstOrNull { it.id == id } }
}

internal data class NetworkAgent(val id: String, val name: String, val serverId: String?, val model: String = NetworkServers.AGENT_MODEL,
    val engine: AgentEngine? = null, val enabled: Boolean = true)

/** What the settings screen needs to manage servers and the agents that run on them. */
internal interface ServerCatalog {
    fun servers(): List<NetworkServer>
    fun endpoint(serverId: String): LanEndpointProvider
    fun add(name: String): NetworkServer
    fun addForSetup(name: String): NetworkServer = error("Setup is unavailable")
    fun createAgent(name: String, serverId: String, model: String, engine: AgentEngine): NetworkAgent = error("Setup is unavailable")
    fun rename(serverId: String, name: String)
    fun setOffered(serverId: String, offered: Boolean)

    /** Deletes address, token and certificate. Refuses while an agent uses the server. */
    fun remove(serverId: String)

    fun agents(): List<NetworkAgent>
    fun previewAgent(serverId: String, model: String, engine: AgentEngine): LanEndpointProvider = endpoint(serverId)
    fun agentEndpoint(agentId: String): LanEndpointProvider
    fun addAgent(name: String): NetworkAgent

    /** Saves name, server and model of the agent with the same ID. */
    fun updateAgent(agent: NetworkAgent)
    fun removeAgent(agentId: String)
}

/**
 * The owner's servers. Each keeps address, token and certificate in its own preferences file, so a
 * request can never combine the address of one server with the token of another.
 *
 * Up to 1.0 there was one LAN server and one agent endpoint. They stay in their files and are listed
 * as the servers [LAN_SERVER] and [AGENT_SERVER]; nothing has to be copied.
 */
internal class NetworkServers(
    private val context: Context,
    private val encrypt: (String) -> String = LanTokenCipher::encrypt,
) : ServerCatalog {
    /** Holds the lists of servers and agents, but no address or token. */
    private val index = context.getSharedPreferences("network-servers", Context.MODE_PRIVATE)

    override fun servers(): List<NetworkServer> {
        val stored = index.getString(KEY_SERVERS, null) ?: return releasedServers()
        val array = JSONArray(stored)
        return (0 until array.length()).map(array::getJSONObject).map {
            NetworkServer(it.getString("id"), it.getString("name"), it.getBoolean("offered"))
        }
    }

    private fun releasedServers() = listOfNotNull(
        NetworkServer(LAN_SERVER, "LAN"),
        NetworkServer(AGENT_SERVER, "Agent-Server", offered = false).takeIf { settings(AGENT_SERVER).all.isNotEmpty() },
    )

    override fun endpoint(serverId: String): LanInferenceProvider {
        val server = find(serverId)
        return LanInferenceProvider(settings(serverId), id = server.id, label = server.name, encrypt = encrypt)
    }

    /** The provider for a client request, or null if no offered server has this ID. */
    fun offeredProvider(serverId: String): LanInferenceProvider? =
        servers().firstOrNull { it.id == serverId && it.offered }?.let { endpoint(it.id) }

    override fun add(name: String): NetworkServer = change { servers ->
        // IDs are never reused: a client that remembers a removed server must not reach another one.
        val added = NetworkServer("lan-" + newId(), validName(name, taken = servers.map { it.name }))
        save(servers + added)
        added
    }

    override fun addForSetup(name: String): NetworkServer = change { servers ->
        val added = NetworkServer("lan-" + newId(), validName(name, servers.map { it.name }), offered = false)
        save(servers + added)
        added
    }

    override fun createAgent(name: String, serverId: String, model: String, engine: AgentEngine): NetworkAgent = change { servers ->
        require(servers.any { it.id == serverId }) { "Unknown server." }
        require(model.trim().length in 1..MAX_MODEL_LENGTH && !model.trim().equals("auto", true) && model.none(Char::isISOControl)) { "Invalid agent ID." }
        val agent = NetworkAgent("agent-" + newId(), validName(name, agents().map { it.name }), serverId, model.trim(), engine, enabled = false)
        saveAgents(agents() + agent)
        agent
    }

    override fun rename(serverId: String, name: String) = change { servers ->
        val clean = validName(name, taken = servers.filterNot { it.id == find(serverId).id }.map { it.name })
        save(servers.map { if (it.id == serverId) it.copy(name = clean) else it })
    }

    override fun setOffered(serverId: String, offered: Boolean) = change { servers ->
        save(servers.map { if (it.id == serverId) it.copy(offered = offered) else it })
    }

    override fun remove(serverId: String) = change { servers ->
        check(agents().none { it.serverId == serverId }) { SERVER_IN_USE }
        // Requests that hold the preferences must lose the token too, so clear before deleting.
        check(settings(find(serverId).id).edit().clear().commit()) { "Server could not be removed." }
        save(servers.filterNot { it.id == serverId })
        context.deleteSharedPreferences(fileName(serverId))
        Unit
    }

    override fun agents(): List<NetworkAgent> {
        val known = servers().map { it.id }
        val stored = index.getString(KEY_AGENTS, null)
            ?: return listOf(NetworkAgent(AGENT, "Pydantic AI", (index.getString(KEY_AGENT_SERVER, null) ?: AGENT_SERVER).takeIf { it in known }))
        val array = JSONArray(stored)
        return (0 until array.length()).map(array::getJSONObject).map { item ->
            val engineId = item.optString("engine")
            val engine = AgentEngine.fromId(engineId)
            NetworkAgent(item.getString("id"), item.getString("name"), item.optString("server").takeIf { it in known }, item.getString("model"),
                engine, item.optBoolean("enabled", true) && (engineId.isBlank() || engine != null))
        }
    }

    override fun previewAgent(serverId: String, model: String, engine: AgentEngine): LanInferenceProvider {
        val server = find(serverId)
        return LanInferenceProvider(settings(serverId), id = "setup-preview", label = engine.title,
            agentModel = model, server = server.name, encrypt = encrypt, engine = engine)
    }

    override fun agentEndpoint(agentId: String): LanInferenceProvider =
        requireNotNull(agentProvider(agentId)) { "Unknown agent." }

    /** The provider for a client request, or null if there is no such agent. It keeps its server even if the agent moves. */
    fun agentProvider(agentId: String): LanInferenceProvider? {
        val agent = agents().firstOrNull { it.id == agentId } ?: return null
        val server = servers().firstOrNull { it.id == agent.serverId }
        return LanInferenceProvider(settings(server?.id ?: NO_SERVER), id = agent.id, label = agent.name,
            agentModel = agent.model, server = server?.name.orEmpty(), encrypt = encrypt, engine = agent.engine, enabled = agent.enabled)
    }

    override fun addAgent(name: String): NetworkAgent = change {
        val added = NetworkAgent("agent-" + newId(), validName(name, taken = agents().map { it.name }), serverId = null)
        saveAgents(agents() + added)
        added
    }

    override fun updateAgent(agent: NetworkAgent) = change { servers ->
        val others = agents().filterNot { it.id == agent.id }
        require(others.size < agents().size) { "Unknown agent." }
        require(agent.serverId == null || servers.any { it.id == agent.serverId }) { "Unknown server." }
        val model = agent.model.trim()
        require(agent.engine == null || !model.equals("auto", true)) { "Explicit model ID required." }
        require(model.length in 1..MAX_MODEL_LENGTH && model.none(Char::isISOControl)) { "Invalid agent ID." }
        val clean = agent.copy(name = validName(agent.name, taken = others.map { it.name }), model = model)
        saveAgents(agents().map { if (it.id == agent.id) clean else it })
    }

    override fun removeAgent(agentId: String) = change { saveAgents(agents().filterNot { it.id == agentId }) }

    private fun saveAgents(agents: List<NetworkAgent>) {
        val array = JSONArray(agents.map {
            JSONObject().put("id", it.id).put("name", it.name).put("server", it.serverId.orEmpty()).put("model", it.model).put("engine", it.engine?.id.orEmpty()).put("enabled", it.enabled)
        })
        check(index.edit().putString(KEY_AGENTS, array.toString()).commit()) { "Agents could not be saved." }
    }

    private fun newId() = UUID.randomUUID().toString().take(13)

    private fun find(serverId: String) = requireNotNull(servers().firstOrNull { it.id == serverId }) { "Unknown server." }

    private fun <T> change(action: (List<NetworkServer>) -> T): T = synchronized(LOCK) { action(servers()) }

    private fun save(servers: List<NetworkServer>) {
        val array = JSONArray(servers.map { JSONObject().put("id", it.id).put("name", it.name).put("offered", it.offered) })
        check(index.edit().putString(KEY_SERVERS, array.toString()).commit()) { "Servers could not be saved." }
    }

    private fun validName(name: String, taken: List<String>): String {
        val clean = name.trim()
        require(clean.length in 1..MAX_NAME_LENGTH && clean.none(Char::isISOControl)) { "Invalid name." }
        require(isNameFree(clean, taken)) { "This name is already used." }
        return clean
    }

    private fun settings(serverId: String) = context.getSharedPreferences(fileName(serverId), Context.MODE_PRIVATE)

    private fun fileName(serverId: String) = when (serverId) {
        LAN_SERVER -> "lan-provider"
        AGENT_SERVER -> "agent-provider"
        else -> "server-$serverId"
    }

    companion object {
        const val LAN_SERVER = ProviderIds.LAN
        const val AGENT_SERVER = "agent-server"
        const val AGENT = "agent"
        const val AGENT_MODEL = "localchat-agent"
        const val MAX_NAME_LENGTH = 40
        const val SERVER_IN_USE = "The server is still used by an agent."
        private const val KEY_SERVERS = "servers"
        const val MAX_MODEL_LENGTH = 200
        private const val KEY_AGENTS = "agents"
        private const val KEY_AGENT_SERVER = "agent-server"
        private const val NO_SERVER = "none"
        private val LOCK = Any()

        fun isNameFree(name: String, taken: List<String>): Boolean = taken.none { it.equals(name.trim(), ignoreCase = true) }
    }
}

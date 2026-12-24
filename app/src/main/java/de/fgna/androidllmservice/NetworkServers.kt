package de.fgna.androidllmservice

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** A machine that answers requests. [offered] servers appear to client apps as a profile with the same ID. */
internal data class NetworkServer(val id: String, val name: String, val offered: Boolean = true)

/** What the settings screen needs to manage servers and the agent that runs on one of them. */
internal interface ServerCatalog {
    fun servers(): List<NetworkServer>
    fun endpoint(serverId: String): LanEndpointProvider
    fun add(name: String): NetworkServer
    fun rename(serverId: String, name: String)
    fun setOffered(serverId: String, offered: Boolean)

    /** Deletes address, token and certificate. Refuses while an agent uses the server. */
    fun remove(serverId: String)

    /** Null until the owner has chosen a server for the agent. */
    fun agentServerId(): String?
    fun setAgentServer(serverId: String)
    fun agent(): LanEndpointProvider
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
        val added = NetworkServer("lan-" + UUID.randomUUID().toString().take(13), validName(name, null, servers))
        save(servers + added)
        added
    }

    override fun rename(serverId: String, name: String) = change { servers ->
        val clean = validName(name, find(serverId).id, servers)
        save(servers.map { if (it.id == serverId) it.copy(name = clean) else it })
    }

    override fun setOffered(serverId: String, offered: Boolean) = change { servers ->
        save(servers.map { if (it.id == serverId) it.copy(offered = offered) else it })
    }

    override fun remove(serverId: String) = change { servers ->
        check(agentServerId() != serverId) { SERVER_IN_USE }
        // Requests that hold the preferences must lose the token too, so clear before deleting.
        check(settings(find(serverId).id).edit().clear().commit()) { "Server could not be removed." }
        save(servers.filterNot { it.id == serverId })
        context.deleteSharedPreferences(fileName(serverId))
        Unit
    }

    override fun agentServerId(): String? {
        val known = servers().map { it.id }
        return (index.getString(KEY_AGENT_SERVER, null) ?: AGENT_SERVER).takeIf { it in known }
    }

    override fun setAgentServer(serverId: String) = change { servers ->
        save(servers, agentServer = find(serverId).id)
    }

    override fun agent(): LanInferenceProvider =
        LanInferenceProvider(settings(agentServerId() ?: AGENT_SERVER), id = AGENT, label = "Pydantic AI", agentModel = AGENT_MODEL, encrypt = encrypt)

    private fun find(serverId: String) = requireNotNull(servers().firstOrNull { it.id == serverId }) { "Unknown server." }

    private fun <T> change(action: (List<NetworkServer>) -> T): T = synchronized(LOCK) { action(servers()) }

    private fun save(servers: List<NetworkServer>, agentServer: String? = agentServerId()) {
        val array = JSONArray(servers.map { JSONObject().put("id", it.id).put("name", it.name).put("offered", it.offered) })
        val saved = index.edit().putString(KEY_SERVERS, array.toString()).putString(KEY_AGENT_SERVER, agentServer).commit()
        check(saved) { "Servers could not be saved." }
    }

    private fun validName(name: String, id: String?, servers: List<NetworkServer>): String {
        val clean = name.trim()
        require(clean.length in 1..MAX_NAME_LENGTH && clean.none(Char::isISOControl)) { "Invalid server name." }
        require(isNameFree(clean, id, servers)) { "Another server already has this name." }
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
        private const val KEY_AGENT_SERVER = "agent-server"
        private val LOCK = Any()

        fun isNameFree(name: String, id: String?, servers: List<NetworkServer>): Boolean =
            servers.none { it.id != id && it.name.equals(name.trim(), ignoreCase = true) }
    }
}

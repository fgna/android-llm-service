package de.fgna.androidllmservice

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NetworkServersTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val pin = "ab".repeat(32)
    private fun token(name: String) = "synthetic-token-0123456789abcdef-$name"
    private fun catalog() = NetworkServers(context, encrypt = { "encrypted:$it" })
    private fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun released(file: String, url: String, model: String, token: String, pin: String = "") = prefs(file).edit()
        .putString("base-url", url).putString("model", model).putString("encrypted-token", token)
        .putString("certificate-sha256", pin).commit()
    private fun profiles() = JSONArray(ProviderRegistry(context, ModelStore(context)).profilesJson()).let { all ->
        (0 until all.length()).map(all::getJSONObject).associate { it.getString("id") to it.getString("label") to it.getBoolean("ready") }
    }

    private fun moveAgent(serverId: String) = catalog().updateAgent(catalog().agents().first().copy(serverId = serverId))

    @Test
    fun releasedSettingsBecomeServersWithoutLoss() {
        released("lan-provider", "https://lan.example/v1", "qwen", "secret-lan", pin)
        released("agent-provider", "https://agent.example/v1", "localchat-agent", "secret-agent")
        val before = prefs("lan-provider").all to prefs("agent-provider").all
        assertEquals(listOf("lan", "agent-server"), catalog().servers().map { it.id })
        assertEquals(mapOf(("on-device" to "On-device") to false, ("lan" to "LAN") to true, ("agent" to "Pydantic AI") to true), profiles())

        catalog().add("Office") // Writes the list for the first time.
        assertEquals(before, prefs("lan-provider").all to prefs("agent-provider").all)
        assertEquals("agent-server", catalog().agents().single().serverId)
        assertEquals("https://agent.example/v1", catalog().agentEndpoint("agent").savedBaseUrl())
        assertEquals("localchat-agent", catalog().agentEndpoint("agent").profile().modelName)
        assertEquals("https://lan.example/v1", catalog().endpoint("lan").savedBaseUrl())
        assertEquals(pin, catalog().endpoint("lan").savedFingerprint())
    }

    @Test
    fun newInstallationStartsWithOneEmptyServerAndNoAgent() {
        assertEquals(listOf("lan"), catalog().servers().map { it.id })
        assertNull(catalog().agents().single().serverId)
        assertFalse(catalog().agentEndpoint("agent").profile().ready)
    }

    @Test
    fun everyServerKeepsItsOwnCredentials() {
        val first = catalog().add("First")
        val second = catalog().add("Second")
        catalog().endpoint(first.id).configure("https://first.example", "a", token("first"), pin)
        catalog().endpoint(second.id).configure("https://second.example", "b", token("second"))
        val files = listOf(first, second).map { prefs("server-${it.id}") }
        assertEquals(listOf("https://first.example", "https://second.example"), files.map { it.getString("base-url", null) })
        assertEquals(listOf("first", "second").map { "encrypted:" + token(it) }, files.map { it.getString("encrypted-token", null) })
        assertEquals(listOf(pin, ""), files.map { it.getString("certificate-sha256", null) })
        // An address change needs the token again, even if another server already knows that address.
        assertEquals(TOKEN_REQUIRED_FOR_ENDPOINT,
            runCatching { catalog().endpoint(second.id).configure("https://first.example", "b") }.exceptionOrNull()?.message)
    }

    @Test
    fun startedRequestsStayOnTheirServerWhenTheAgentMoves() {
        val first = catalog().add("First")
        val second = catalog().add("Second")
        catalog().endpoint(first.id).configure("https://first.example", "a", token("first"))
        catalog().endpoint(second.id).configure("https://second.example", "b", token("second"))
        moveAgent(first.id)
        val running = catalog().agentEndpoint("agent")
        moveAgent(second.id)
        assertEquals("https://first.example", running.savedBaseUrl())
        assertEquals("https://second.example", catalog().agentEndpoint("agent").savedBaseUrl())
    }

    @Test
    fun removedServerLosesItsCredentialsAndItsIdIsNotReused() {
        val server = catalog().add("Office")
        val endpoint = catalog().endpoint(server.id).apply { configure("https://office.example", "m", token("office")) }
        catalog().remove(server.id)
        assertFalse(endpoint.hasSavedToken())
        assertNull(catalog().offeredProvider(server.id))
        assertFalse(catalog().add("Office").id == server.id)
        val registry = ProviderRegistry(context, ModelStore(context))
        assertTrue(runCatching { registry.provider(server.id) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun serverOfTheAgentCannotBeRemoved() {
        val server = catalog().add("Office")
        catalog().endpoint(server.id).configure("https://office.example", "m", token("office"))
        moveAgent(server.id)
        assertEquals(NetworkServers.SERVER_IN_USE, runCatching { catalog().remove(server.id) }.exceptionOrNull()?.message)
        assertTrue(catalog().endpoint(server.id).hasSavedToken())
        moveAgent("lan")
        catalog().remove(server.id)
        assertEquals(listOf("lan"), catalog().servers().map { it.id })
    }

    @Test
    fun clientsSeeOnlyOfferedServersUnderTheirNames() {
        val server = catalog().add("Office")
        assertEquals("Office", profiles().keys.toMap()[server.id])
        catalog().rename(server.id, " Home ")
        assertEquals("Home", profiles().keys.toMap()[server.id])
        catalog().setOffered(server.id, false)
        assertFalse(server.id in profiles().keys.toMap())
        assertNull(catalog().offeredProvider(server.id))
        assertEquals(setOf("on-device", "lan", "agent"), profiles().keys.toMap().keys)
    }

    @Test
    fun namesAreCheckedAndUnique() {
        val server = catalog().add("Office")
        listOf("", " ", "a\nb", "x".repeat(41), "lan").forEach {
            assertTrue(it, runCatching { catalog().rename(server.id, it) }.isFailure)
            assertTrue(it, runCatching { catalog().add(it) }.isFailure)
        }
        catalog().rename(server.id, "OFFICE")
        assertEquals(listOf("LAN", "OFFICE"), catalog().servers().map { it.name })
    }

    @Test
    fun severalAgentsShareAServerButKeepTheirOwnIdentity() {
        val server = catalog().add("Office")
        catalog().endpoint(server.id).configure("https://office.example", "m", token("office"))
        moveAgent(server.id)
        val writer = catalog().addAgent("Writer")
        assertFalse(catalog().agentEndpoint(writer.id).profile().ready) // No server chosen yet.
        catalog().updateAgent(writer.copy(serverId = server.id, model = " writer-agent "))
        val profiles = listOf("agent", writer.id).map { catalog().agentEndpoint(it).profile() }
        assertEquals(listOf("agent", writer.id), profiles.map { it.id })
        assertEquals(listOf("localchat-agent", "writer-agent"), profiles.map { it.modelName })
        assertTrue(profiles.all { it.ready && it.agent && it.server == "Office" })

        val running = checkNotNull(catalog().agentProvider(writer.id))
        catalog().updateAgent(catalog().agents().last().copy(serverId = "lan"))
        assertEquals("https://office.example", running.savedBaseUrl())
        catalog().removeAgent(writer.id)
        assertNull(catalog().agentProvider(writer.id))
        assertTrue(catalog().endpoint(server.id).hasSavedToken())
        assertEquals(listOf("agent"), catalog().agents().map { it.id })
    }

    @Test
    fun agentChoiceOfAnEarlierBuildIsKept() {
        val server = catalog().add("Office")
        prefs("network-servers").edit().putString("agent-server", server.id).commit()
        assertEquals(server.id, catalog().agents().single().serverId)
    }

    @Test
    fun clientsLearnTypeAndServerOfEveryProfile() {
        moveAgent("lan")
        val all = JSONArray(ProviderRegistry(context, ModelStore(context)).profilesJson())
        val described = (0 until all.length()).map(all::getJSONObject).map { it.getString("id") + "/" + it.getString("type") + "/" + it.getString("server") }
        assertEquals(listOf("on-device/model/", "lan/model/LAN", "agent/agent/LAN"), described)
        assertEquals(listOf(null, true, null), (0 until all.length()).map { all.getJSONObject(it).opt("thinking") }) // Only a server's model can be told to.
    }

    @Test
    fun agentNamesAndIdsAreChecked() {
        val agent = catalog().addAgent("Writer")
        assertTrue(runCatching { catalog().addAgent("pydantic ai") }.isFailure)
        assertTrue(runCatching { catalog().updateAgent(agent.copy(name = "Pydantic AI")) }.isFailure)
        assertTrue(runCatching { catalog().updateAgent(agent.copy(model = " ")) }.isFailure)
        assertTrue(runCatching { catalog().updateAgent(agent.copy(serverId = "missing")) }.isFailure)
        assertTrue(runCatching { catalog().updateAgent(agent.copy(id = "missing")) }.isFailure)
        assertEquals(agent, catalog().agents().last())
    }
}

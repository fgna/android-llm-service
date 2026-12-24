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

    @Test
    fun releasedSettingsBecomeServersWithoutLoss() {
        released("lan-provider", "https://lan.example/v1", "qwen", "secret-lan", pin)
        released("agent-provider", "https://agent.example/v1", "localchat-agent", "secret-agent")
        val before = prefs("lan-provider").all to prefs("agent-provider").all
        assertEquals(listOf("lan", "agent-server"), catalog().servers().map { it.id })
        assertEquals(mapOf(("on-device" to "On-device") to false, ("lan" to "LAN") to true, ("agent" to "Pydantic AI") to true), profiles())

        catalog().add("Office") // Writes the list for the first time.
        assertEquals(before, prefs("lan-provider").all to prefs("agent-provider").all)
        assertEquals("agent-server", catalog().agentServerId())
        assertEquals("https://agent.example/v1", catalog().agent().savedBaseUrl())
        assertEquals("localchat-agent", catalog().agent().profile().modelName)
        assertEquals("https://lan.example/v1", catalog().endpoint("lan").savedBaseUrl())
        assertEquals(pin, catalog().endpoint("lan").savedFingerprint())
    }

    @Test
    fun newInstallationStartsWithOneEmptyServerAndNoAgent() {
        assertEquals(listOf("lan"), catalog().servers().map { it.id })
        assertNull(catalog().agentServerId())
        assertFalse(catalog().agent().profile().ready)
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
        catalog().setAgentServer(first.id)
        val running = catalog().agent()
        catalog().setAgentServer(second.id)
        assertEquals("https://first.example", running.savedBaseUrl())
        assertEquals("https://second.example", catalog().agent().savedBaseUrl())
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
        catalog().setAgentServer(server.id)
        assertEquals(NetworkServers.SERVER_IN_USE, runCatching { catalog().remove(server.id) }.exceptionOrNull()?.message)
        assertTrue(catalog().endpoint(server.id).hasSavedToken())
        catalog().setAgentServer("lan")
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
}

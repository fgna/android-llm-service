package de.fgna.androidllmservice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentProfilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val catalog = NetworkServers(context, encrypt = { "test:$it" })
    @Test fun cliProfilesRequireAnExplicitModelAndDisabledCapabilitiesDoNotCallTheHost() = kotlinx.coroutines.runBlocking {
        val server = catalog.addForSetup("Private")
        assertTrue(runCatching { catalog.createAgent("Codex", server.id, "auto", AgentEngine.CODEX) }.isFailure)
        val agent = catalog.createAgent("Codex", server.id, "exact-model", AgentEngine.CODEX)
        val failure = runCatching { catalog.agentEndpoint(agent.id).discoverCapabilities() }.exceptionOrNull()
        assertEquals(ProviderErrorCodes.PROVIDER_NOT_READY, (failure as ProviderException).errorCode)
    }

    @Test fun cliProfilesAreIndependentAndDisabledUntilReviewed() {
        val server = catalog.addForSetup("Private host")
        assertFalse(server.offered)
        catalog.endpoint(server.id).configure("https://host.example", "auto", "synthetic-token-0123456789abcdefghijk")
        AgentEngine.entries.forEach { engine ->
            val agent = catalog.createAgent(engine.title, server.id, "provider/model", engine)
            assertFalse(agent.enabled)
            assertEquals(engine, catalog.agents().last().engine)
            assertFalse(catalog.agentEndpoint(agent.id).profile().ready)
            val registry = ProviderRegistry(context, ModelStore(context))
            assertFalse(registry.profilesJson().contains(agent.id))
            catalog.updateAgent(agent.copy(enabled = true))
            assertTrue(catalog.agentEndpoint(agent.id).profile().ready)
            val profiles = JSONArray(registry.profilesJson())
            val profile = (0 until profiles.length()).map(profiles::getJSONObject).single { it.getString("id") == agent.id }
            assertEquals(engine.id, profile.getString("engine"))
        }
    }
}

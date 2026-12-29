package de.fgna.androidllmservice

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentSetupTest {
    @Test fun allEnginesInspectWithoutGeneratingAndRetrySyntheticFailures() = runBlocking {
        AgentEngine.entries.forEach { engine ->
            val draft = AgentSetup().apply { this.engine = engine; serverId = "existing"; model = "provider/model" }
            val endpoint = Endpoint(engine)
            draft.inspect(endpoint)
            assertNotNull(draft.inspected)
            assertEquals(0, endpoint.calls)
            endpoint.failure = ProviderException("QUOTA_EXCEEDED", "secret credential and prompt")
            draft.synthetic(endpoint)
            assertFalse(draft.validated(endpoint))
            assertTrue(draft.status.contains("quota"))
            assertFalse(draft.status.contains("secret"))
            endpoint.failure = null
            draft.synthetic(endpoint)
            assertTrue(draft.validated(endpoint))
            assertEquals("OK", draft.result?.text)
            assertEquals(engine.title + " · provider/model\nOK", draft.status)
            draft.model = "changed"
            assertFalse(draft.validated(endpoint))
        }
    }
    @Test fun checkpointResumesChoicesWithoutSecretsOrValidation() = runBlocking {
        val draft = AgentSetup().apply { engine = AgentEngine.OPENCODE; serverId = "private"; model = "provider/model"; name = "Writer"; step = 3 }
        val endpoint = Endpoint(AgentEngine.OPENCODE)
        draft.synthetic(endpoint)
        val saved = draft.checkpoint()
        assertFalse(saved.contains("OK"))
        assertFalse(saved.contains("token"))
        val resumed = AgentSetup(saved)
        assertEquals(1, resumed.step)
        assertEquals("private", resumed.serverId)
        assertEquals(AgentEngine.OPENCODE, resumed.engine)
        assertFalse(resumed.validated(endpoint))
        assertFalse(resumed.busy)
        assertEquals("", resumed.status)
        draft.back()
        assertEquals(2, draft.step)
        assertFalse(draft.validated(endpoint))
    }
    @Test fun generatedCommandsNeverContainOwnerFields() {
        val draft = AgentSetup().apply { name = "secret"; model = "secret"; serverId = "secret" }
        AgentEngine.entries.forEach { engine ->
            draft.engine = engine
            assertTrue(draft.setupCommand.contains("--engine ${engine.id}"))
            assertTrue(draft.setupCommand.contains("--adapter-version 1"))
            assertFalse(draft.setupCommand.contains("secret"))
        }
    }
    @Test fun transportProviderEntitlementAndRuntimeErrorsStayDistinctAndRedacted() {
        listOf("AUTH_REQUIRED", "ENTITLEMENT_REQUIRED", "QUOTA_EXCEEDED", "RUNTIME_FAILURE", "ISOLATION_REQUIRED", "ENGINE_UNAVAILABLE").forEach { code ->
            assertFalse(agentDiagnostic(ProviderException(code, "secret")).contains("secret"))
        }
        assertEquals("AUTH_REQUIRED", agentFailureCode(502, """{"error":{"code":"AUTH_REQUIRED","detail":"secret"}}"""))
        assertEquals("TRANSPORT_AUTH_REQUIRED", agentFailureCode(401, "secret"))
        assertNull(agentFailureCode(502, """{"error":{"code":"secret"}}"""))
    }
    private class Endpoint(val engine: AgentEngine) : LanEndpointProvider {
        override val id = "existing"
        override var temperature: Double? = null
        override var thinking = true
        override var images = false
        var calls = 0
        var failure: Exception? = null
        override fun savedBaseUrl() = "https://private.example"
        override fun savedFingerprint() = ""
        override fun hasSavedToken() = true
        override fun profile() = ProviderProfile(id, "Existing", "provider/model", true)
        override fun configure(baseUrl: String, model: String, token: String, fingerprint: String, confirmCertificateChange: Boolean) = Unit
        override suspend fun inspectAgent() = JSONObject().put("model", "provider/model").put("engine", engine.id)
            .put("cli_version", "fixture").put("authentication", "configured_unverified")
        override suspend fun generate(prompt: String): GenerationResult {
            assertEquals("Reply with OK.", prompt)
            calls++
            failure?.let { throw it }
            return GenerationResult("OK", 0, 1, false, id, "provider/model")
        }
    }
}

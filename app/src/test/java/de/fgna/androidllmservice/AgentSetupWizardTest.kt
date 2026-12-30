package de.fgna.androidllmservice

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class AgentSetupWizardTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val catalog = Catalog()
    private fun render() {
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AgentsCard(androidx.compose.runtime.remember { NetworkSettingsState(catalog) }) { _, en -> en } } } }
    }
    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun field(label: String, value: String) = compose.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextReplacement(value)
    private fun client() {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = "example.agentclient"
            applicationInfo = ApplicationInfo().apply { packageName = "example.agentclient"; uid = 13000 }
            requestedPermissions = arrayOf(NetworkClientGrant.PERMISSION)
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature("1234"))) }
        })
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(NetworkClientGrant.CLIENT_ACTION), ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = "example.agentclient"; name = "ClientActivity" }
        })
    }

    @Test fun allThreeEnginesReuseTheExistingHostAndSaveOnlyAfterSyntheticReview() {
        client()
        render()
        AgentEngine.entries.forEach { engine ->
            click("Set up agent")
            click(engine.title)
            click("Existing host")
            click("Next")
            compose.onNodeWithText("Copy setup command").performScrollTo().assertExists()
            field("Exact model/agent ID on host", "provider/model")
            click("Check host / retry")
            assertEquals(engine.ordinal, catalog.generations)
            assertTrue(catalog.agents().none { it.engine == engine })
            click("Next")
            click("Authorize and run synthetic prompt")
            click("Next")
            field("Profile name", "Profile ${engine.id}")
            compose.onNodeWithContentDescription("Approve example.agentclient").assertDoesNotExist()
            compose.onNodeWithText("App access", substring = true).assertExists()
            click("Review and save profile")
            compose.runOnIdle {
                assertEquals(engine, catalog.agents().last().engine)
                assertTrue(catalog.agents().last().enabled)
                assertFalse(NetworkClientGrant(context).isGranted("example.agentclient"))
                assertEquals(1, catalog.servers().size)
            }
        }
        assertEquals(3, catalog.generations)
    }

    @Test fun backCancelRetryAndCheckpointDoNotLeaveEnabledProfiles() {
        render()
        click("Set up agent")
        click("Existing host")
        click("Next")
        field("Exact model/agent ID on host", "provider/model")
        catalog.failure = true
        click("Check host / retry")
        compose.onNodeWithText("Provider login is required on the host. Credentials must stay on the host.").performScrollTo().assertExists()
        assertEquals(0, catalog.generations)
        catalog.failure = false
        click("Check host / retry")
        click("Next")
        click("Back")
        compose.onNodeWithText("Check host / retry").performScrollTo().assertExists()
        click("Save checkpoint and resume later")
        assertTrue(catalog.agents().isEmpty())
        compose.onNodeWithText("Setup checkpoint saved. Open Set up agent to resume.").performScrollTo().assertExists()
        click("Set up agent")
        compose.onNode(hasSetTextAction() and hasText("Exact model/agent ID on host")).assertTextContains("provider/model")
        click("Cancel")
        assertTrue(catalog.agents().isEmpty())
        assertFalse(context.getSharedPreferences("agent-setup-checkpoint", Context.MODE_PRIVATE).contains("draft"))
    }

    private class Catalog : ServerCatalog {
        private var entries = emptyList<NetworkAgent>()
        var failure = false
        var generations = 0
        private val server = NetworkServer("existing", "Existing host")
        override fun servers() = listOf(server)
        override fun agents() = entries
        override fun endpoint(serverId: String) = Endpoint(null, "auto")
        override fun previewAgent(serverId: String, model: String, engine: AgentEngine) = Endpoint(engine, model)
        override fun agentEndpoint(agentId: String) = Endpoint(entries.single { it.id == agentId }.engine, "provider/model")
        override fun createAgent(name: String, serverId: String, model: String, engine: AgentEngine) =
            NetworkAgent("agent-${entries.size}", name, serverId, model, engine, false).also { entries += it }
        override fun updateAgent(agent: NetworkAgent) { entries = entries.map { if (it.id == agent.id) agent else it } }
        override fun addAgent(name: String): NetworkAgent = error("Unused")
        override fun add(name: String): NetworkServer = error("Unused")
        override fun rename(serverId: String, name: String) = Unit
        override fun setOffered(serverId: String, offered: Boolean) = Unit
        override fun remove(serverId: String) = Unit
        override fun removeAgent(agentId: String) = Unit
        private inner class Endpoint(val engine: AgentEngine?, val model: String) : LanEndpointProvider {
            override val id = "existing"
            override var temperature: Double? = null
            override var thinking = true
            override var images = false
            override fun savedBaseUrl() = "https://existing.example"
            override fun savedFingerprint() = ""
            override fun hasSavedToken() = true
            override fun profile() = ProviderProfile(id, "Existing", model, true)
            override fun configure(baseUrl: String, model: String, token: String, fingerprint: String, confirmCertificateChange: Boolean) = Unit
            override suspend fun inspectAgent(): JSONObject {
                if (failure) throw ProviderException("AUTH_REQUIRED", "secret not shown")
                return JSONObject().put("engine", engine?.id).put("model", model).put("cli_version", "fixture").put("authentication", "configured_unverified")
            }
            override suspend fun generate(prompt: String): GenerationResult {
                assertEquals("Reply with OK.", prompt)
                generations++
                return GenerationResult("OK", 0, 1, false, id, model)
            }
        }
    }
}

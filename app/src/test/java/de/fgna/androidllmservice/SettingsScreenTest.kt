package de.fgna.androidllmservice

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.SocketTimeoutException
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val german get() = Locale.getDefault().language == "de"
    private fun tr(de: String, en: String) = if (german) de else en
    private val remote = Endpoint("lan", "remote-model")
    private val agents = Endpoint("agent", "agent-model")

    private fun render(restoration: StateRestorationTester) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        restoration.setContent {
            MaterialTheme {
                AppScreen(
                    onDevice = OnDeviceViewModel(context.applicationContext as android.app.Application, FakeModels()),
                    networkGrant = NetworkClientGrant(context),
                    lanProvider = remote,
                    agentProvider = agents,
                )
            }
        }
    }

    private fun tab(title: String) = compose.onNodeWithText(title).performClick()
    private fun field(label: String) = compose.onNode(hasText(label) and hasSetTextAction())
    private fun edit(label: String, value: String) {
        field(label).performScrollTo().performTextReplacement(value)
    }
    private fun modelField() = field(tr("Modell-ID", "Model ID"))
    private fun click(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    @Test
    fun navigationRetainsSeparateDraftsAndRestorationDropsUnsavedCredentials() {
        val restoration = StateRestorationTester(compose)
        render(restoration)
        tab("Remote")
        edit("HTTPS URL", "https://remote-draft.example/v1")
        edit(tr("Modell-ID", "Model ID"), "remote-draft")
        edit("Bearer token · ********", "synthetic-remote-draft")
        edit("SHA-256 certificate fingerprint", "remote-fingerprint")
        compose.onNodeWithText(tr("Verbindung testen", "Test connection")).performScrollTo().assertIsNotEnabled()

        tab("Agents")
        modelField().assertTextContains("agent-model")
        edit(tr("Modell-ID", "Model ID"), "agent-saved")
        click(tr("Speichern", "Save"))
        edit(tr("Modell-ID", "Model ID"), "agent-draft")
        edit("Bearer token · ********", "synthetic-agent-unsaved")

        tab("Remote")
        field("HTTPS URL").assertTextContains("https://remote-draft.example/v1")
        modelField().assertTextContains("remote-draft")
        field("SHA-256 certificate fingerprint").assertTextContains("remote-fingerprint")
        // The password field's displayed length survives navigation, without exposing plaintext.
        field("Bearer token").assertExists()
        tab(tr("Auf Gerät", "On-device"))
        tab("Agents")
        modelField().assertTextContains("agent-draft")
        field("Bearer token").assertExists()

        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Agents").assertIsSelected()
        modelField().assertTextContains("agent-saved")
        field("Bearer token · ********").assertExists()
        tab("Remote")
        modelField().assertTextContains("remote-model")
        field("HTTPS URL").assertTextContains("https://lan.example/v1")
        field("Bearer token · ********").assertExists()
    }

    @Test
    fun connectionAndSaveUpdateVisibleCapabilities() {
        val restoration = StateRestorationTester(compose)
        render(restoration)
        tab("Agents")
        val untested = tr(
            "Noch nicht erkannt. Teste die Verbindung, um Fähigkeiten zu erkennen.",
            "Not discovered yet. Test the connection to discover capabilities.",
        )
        compose.onNodeWithText(untested).performScrollTo().assertIsDisplayed()
        agents.fail = true
        click(tr("Verbindung testen", "Test connection"))
        compose.onNodeWithText(tr("Fähigkeitserkennung fehlgeschlagen: Network timeout",
            "Capability discovery failed: Network timeout")).performScrollTo().assertIsDisplayed()
        agents.fail = false
        click(tr("Verbindung testen", "Test connection"))
        compose.onNodeWithText(tr("Fähigkeiten: text", "Capabilities: text")).performScrollTo().assertIsDisplayed()
        agents.extra = listOf("github", "web")
        click(tr("Verbindung testen", "Test connection"))
        compose.onNodeWithText(tr("Fähigkeiten: text, github, web", "Capabilities: text, github, web")).performScrollTo().assertIsDisplayed()
        edit(tr("Modell-ID", "Model ID"), "new-agent-model")
        click(tr("Speichern", "Save"))
        compose.onNodeWithText(untested).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(tr("Fähigkeiten: text", "Capabilities: text"), substring = true).assertDoesNotExist()
    }

    @Test
    fun changedCertificateKeepsSavedTokenOnlyAfterConfirmation() {
        render(StateRestorationTester(compose))
        val fingerprint = "ab".repeat(32)
        tab("Remote")
        edit("SHA-256 certificate fingerprint", fingerprint)
        click(tr("Speichern", "Save"))
        compose.onNodeWithText(tr("Abbrechen", "Cancel")).performClick()
        org.junit.Assert.assertEquals("", remote.savedFingerprint())
        click(tr("Speichern", "Save"))
        compose.onNodeWithText(tr("Bestätigen", "Confirm")).performClick()
        org.junit.Assert.assertEquals(fingerprint, remote.savedFingerprint())
        compose.onNodeWithText(tr("Verbindung testen", "Test connection")).performScrollTo().assertIsEnabled()
    }

    private class Endpoint(override val id: String, private var model: String) : LanEndpointProvider {
        private var url = "https://${id}.example/v1"
        private var fingerprint = ""
        var fail = false
        var extra = emptyList<String>()
        override suspend fun extraCapabilities() = extra

        override fun savedBaseUrl() = url
        override fun savedFingerprint() = fingerprint
        override fun hasSavedToken() = true
        override fun profile() = ProviderProfile(id = id, label = id, modelName = model,
            ready = true, supportsImage = false)
        override fun configure(baseUrl: String, model: String, token: String, fingerprint: String, confirmCertificateChange: Boolean) {
            check(this.fingerprint == fingerprint || token.isNotEmpty() || confirmCertificateChange)
            url = baseUrl
            this.model = model
            this.fingerprint = fingerprint
        }
        override suspend fun generate(prompt: String): GenerationResult {
            if (fail) throw SocketTimeoutException("synthetic timeout")
            return GenerationResult("OK", 0L, 7L, false, id, model)
        }
    }
}

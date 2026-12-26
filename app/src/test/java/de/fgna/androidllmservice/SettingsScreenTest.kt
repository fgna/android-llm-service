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
    private val agentServer = Endpoint("agent-server", "server-model")
    private val agents = Endpoint("agent", "agent-model")
    private val catalog = FakeCatalog(listOf(remote, agentServer), agents)

    private fun render(restoration: StateRestorationTester) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        restoration.setContent {
            MaterialTheme {
                AppScreen(
                    onDevice = OnDeviceViewModel(context.applicationContext as android.app.Application, FakeModels()),
                    networkGrant = NetworkClientGrant(context),
                    servers = catalog,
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

        click("agent-server")
        modelField().assertTextContains("server-model")
        edit(tr("Modell-ID", "Model ID"), "server-saved")
        click(tr("Speichern", "Save"))
        edit(tr("Modell-ID", "Model ID"), "server-draft")
        edit("Bearer token · ********", "synthetic-server-unsaved")

        click("lan")
        field("HTTPS URL").assertTextContains("https://remote-draft.example/v1")
        modelField().assertTextContains("remote-draft")
        field("SHA-256 certificate fingerprint").assertTextContains("remote-fingerprint")
        // The password field's displayed length survives navigation, without exposing plaintext.
        field("Bearer token").assertExists()
        tab(tr("Auf Gerät", "On-device"))
        tab("Remote")
        click("agent-server")
        modelField().assertTextContains("server-draft")
        field("Bearer token").assertExists()

        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Remote").assertIsSelected()
        click("agent-server")
        modelField().assertTextContains("server-saved")
        field("Bearer token · ********").assertExists()
        click("lan")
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
        click("lan") // Another server may offer something else.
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

    @Test
    fun serversCanBeAddedRenamedOfferedAndRemovedUnlessTheAgentNeedsThem() {
        render(StateRestorationTester(compose))
        fun enterName(value: String) {
            compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement(value)
        }
        val apply = tr("Übernehmen", "Apply")
        tab("Remote")
        click(tr("Server hinzufügen", "Add server"))
        enterName("LAN")
        compose.onNodeWithText(tr("Ein anderer Server heißt schon so.", "Another server already has this name.")).assertExists()
        compose.onNodeWithText(apply).assertIsNotEnabled()
        enterName("Office")
        compose.onNodeWithText(apply).performClick()
        field("HTTPS URL").assertTextContains("https://new.example/v1") // The new server is open.
        click(tr("Apps als Modell anbieten", "Offer to apps as a model"))
        org.junit.Assert.assertFalse(catalog.servers().last().offered)
        click(tr("Umbenennen", "Rename"))
        enterName("Home")
        compose.onNodeWithText(apply).performClick()
        click(tr("Entfernen", "Remove"))
        compose.onNodeWithText(tr("Löschen", "Delete")).performClick()
        compose.onNodeWithText("Home").assertDoesNotExist()
        org.junit.Assert.assertEquals(listOf("lan", "agent-server"), catalog.servers().map { it.id })
        click("agent-server")
        compose.onNodeWithText(tr("Entfernen", "Remove")).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(tr("Wird genutzt von: Helper", "Used by: Helper"), substring = true).assertExists()
    }

    @Test
    fun agentsCanBeAddedMovedAndRemoved() {
        render(StateRestorationTester(compose))
        fun enterName(value: String) {
            compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement(value)
            compose.onNodeWithText(tr("Übernehmen", "Apply")).performClick()
        }
        tab("Agents")
        compose.onNodeWithText("Pydantic AI · agent-server").assertExists()
        click(tr("Agent hinzufügen", "Add agent"))
        enterName("Writer")
        compose.onNodeWithText("Pydantic AI · " + tr("kein Server gewählt", "no server selected")).assertExists()
        click("lan")
        compose.onNodeWithText("Pydantic AI · lan").assertExists()
        click(tr("Agent-ID ändern", "Change agent ID"))
        enterName("writer-agent")
        org.junit.Assert.assertEquals(NetworkAgent("new", "Writer", "lan", "writer-agent"), catalog.agents().last())
        click(tr("Entfernen", "Remove"))
        compose.onNodeWithText(tr("Löschen", "Delete")).performClick()
        compose.onNodeWithText("Writer").assertDoesNotExist()
        org.junit.Assert.assertEquals(listOf("agent"), catalog.agents().map { it.id })
    }

    private class FakeCatalog(endpoints: List<Endpoint>, private val agent: Endpoint) : ServerCatalog {
        private val endpoints = endpoints.associateBy { it.id }.toMutableMap()
        private var servers = endpoints.map { NetworkServer(it.id, it.id) }
        private var agents = listOf(NetworkAgent("agent", "Helper", "agent-server"))
        override fun servers() = servers
        override fun endpoint(serverId: String) = endpoints.getValue(serverId)
        override fun add(name: String) = NetworkServer("new", name).also {
            endpoints[it.id] = Endpoint(it.id, "m")
            servers = servers + it
        }
        private fun change(serverId: String, edit: (NetworkServer) -> NetworkServer) {
            servers = servers.map { if (it.id == serverId) edit(it) else it }
        }
        override fun rename(serverId: String, name: String) = change(serverId) { it.copy(name = name) }
        override fun setOffered(serverId: String, offered: Boolean) = change(serverId) { it.copy(offered = offered) }
        override fun remove(serverId: String) { servers = servers.filterNot { it.id == serverId } }
        override fun agents() = agents
        override fun agentEndpoint(agentId: String) = agent
        override fun addAgent(name: String) = NetworkAgent("new", name, null).also { agents = agents + it }
        override fun updateAgent(agent: NetworkAgent) { agents = agents.map { if (it.id == agent.id) agent else it } }
        override fun removeAgent(agentId: String) { agents = agents.filterNot { it.id == agentId } }
    }

    private class Endpoint(override val id: String, private var model: String) : LanEndpointProvider {
        private var url = "https://${id}.example/v1"
        private var fingerprint = ""
        override var temperature: Double? = null
        override var thinking = true
        override var images = false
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

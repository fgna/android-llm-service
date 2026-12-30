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
    private fun modelField() = field(tr("Modell", "Model"))
    private fun choose(name: String, option: String) {
        compose.onNodeWithContentDescription(tr("Optionen für $name", "Options for $name")).performScrollTo().performClick()
        compose.onNodeWithText(option).performClick()
    }
    private fun advanced() = click(tr("Erweitert", "Advanced"))
    private fun click(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    @Test
    fun navigationRetainsSeparateDraftsAndRestorationDropsUnsavedCredentials() {
        val restoration = StateRestorationTester(compose)
        render(restoration)
        tab(tr("Server & Agenten", "Servers & agents"))
        click("lan") // Servers that work are closed at first.
        edit(tr("Adresse", "Address"), "https://remote-draft.example/v1")
        edit(tr("Modell", "Model"), "remote-draft")
        edit(tr("Token (gespeichert)", "Token (saved)"), "synthetic-remote-draft")
        advanced()
        edit(tr("Zertifikat-Fingerabdruck (SHA-256)", "Certificate fingerprint (SHA-256)"), "remote-fingerprint")
        compose.onNodeWithText(tr("Verbindung testen", "Test connection")).assertDoesNotExist() // Only saved settings can be tested.

        click("agent-server")
        modelField().assertTextContains("server-model")
        edit(tr("Modell", "Model"), "server-saved")
        click(tr("Speichern und testen", "Save and test"))
        edit(tr("Modell", "Model"), "server-draft")
        edit(tr("Token (gespeichert)", "Token (saved)"), "synthetic-server-unsaved")

        click("lan")
        field(tr("Adresse", "Address")).assertTextContains("https://remote-draft.example/v1")
        modelField().assertTextContains("remote-draft")
        advanced()
        field(tr("Zertifikat-Fingerabdruck (SHA-256)", "Certificate fingerprint (SHA-256)")).assertTextContains("remote-fingerprint")
        // The password field's displayed length survives navigation, without exposing plaintext.
        field("Token").assertExists()
        tab(tr("Lokale Modelle", "Local models"))
        tab(tr("Server & Agenten", "Servers & agents"))
        modelField().assertTextContains("remote-draft") // The open server stays open.
        click("agent-server")
        modelField().assertTextContains("server-draft")
        field("Token").assertExists()

        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(tr("Server & Agenten", "Servers & agents")).assertIsSelected()
        click("agent-server")
        modelField().assertTextContains("server-saved")
        field(tr("Token (gespeichert)", "Token (saved)")).assertExists()
        click("lan")
        modelField().assertTextContains("remote-model")
        field(tr("Adresse", "Address")).assertTextContains("https://lan.example/v1")
        field(tr("Token (gespeichert)", "Token (saved)")).assertExists()
    }

    @Test
    fun connectionAndSaveUpdateVisibleCapabilities() {
        val restoration = StateRestorationTester(compose)
        render(restoration)
        tab(tr("Server & Agenten", "Servers & agents"))
        click("Helper")
        val known = tr("Fähigkeiten", "Capabilities")
        compose.onNodeWithText(known, substring = true).assertDoesNotExist()
        agents.fail = true
        click(tr("Verbindung testen", "Test connection"))
        compose.onNodeWithText(tr("Keine Verbindung: Zeitüberschreitung", "No connection: Network timeout")).performScrollTo().assertIsDisplayed()
        agents.fail = false
        click(tr("Verbindung testen", "Test connection"))
        compose.onNodeWithText(tr("Fähigkeiten: text", "Capabilities: text")).performScrollTo().assertIsDisplayed()
        agents.extra = listOf("github", "web")
        click(tr("Verbindung testen", "Test connection"))
        compose.onNodeWithText(tr("Fähigkeiten: text, github, web", "Capabilities: text, github, web")).performScrollTo().assertIsDisplayed()
        click("Helper") // Closing the agent hides its discovered capabilities.
        click("lan") // Another server may offer something else.
        compose.onNodeWithText(known, substring = true).assertDoesNotExist()
    }

    @Test
    fun changedCertificateKeepsSavedTokenOnlyAfterConfirmation() {
        render(StateRestorationTester(compose))
        val fingerprint = "ab".repeat(32)
        tab(tr("Server & Agenten", "Servers & agents"))
        click("lan")
        advanced()
        edit(tr("Zertifikat-Fingerabdruck (SHA-256)", "Certificate fingerprint (SHA-256)"), fingerprint)
        click(tr("Speichern und testen", "Save and test"))
        compose.onNodeWithText(tr("Abbrechen", "Cancel")).performClick()
        org.junit.Assert.assertEquals("", remote.savedFingerprint())
        org.junit.Assert.assertEquals(0, remote.tests) // Nothing is tested before it is saved.
        click(tr("Speichern und testen", "Save and test"))
        compose.onNodeWithText(tr("Bestätigen", "Confirm")).performClick()
        org.junit.Assert.assertEquals(fingerprint, remote.savedFingerprint())
        compose.waitForIdle()
        org.junit.Assert.assertEquals(1, remote.tests)
        compose.onNodeWithText(tr("Verbindung funktioniert", "Connection works")).assertExists()
        compose.onNodeWithText(tr("Verbindung testen", "Test connection")).performScrollTo().assertIsEnabled()
    }

    @Test
    fun serversCanBeAddedRenamedOfferedAndRemovedUnlessTheAgentNeedsThem() {
        render(StateRestorationTester(compose))
        fun enterName(value: String) {
            compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement(value)
        }
        val apply = tr("Übernehmen", "Apply")
        tab(tr("Server & Agenten", "Servers & agents"))
        click(tr("Server hinzufügen", "Add server"))
        enterName("LAN")
        compose.onNodeWithText(tr("Ein anderer Server heißt schon so.", "Another server already has this name.")).assertExists()
        compose.onNodeWithText(apply).assertIsNotEnabled()
        enterName("Office")
        compose.onNodeWithText(apply).performClick()
        field(tr("Adresse", "Address")).assertTextContains("https://new.example/v1") // The new server is open.
        advanced()
        click(tr("Modell in Apps anbieten", "Offer model to apps"))
        org.junit.Assert.assertFalse(catalog.servers().last().offered)
        choose("Office", tr("Umbenennen", "Rename"))
        enterName("Home")
        compose.onNodeWithText(apply).performClick()
        choose("Home", tr("Entfernen", "Remove"))
        compose.onNodeWithText(tr("Löschen", "Delete")).performClick()
        compose.onNodeWithText("Home").assertDoesNotExist()
        org.junit.Assert.assertEquals(listOf("lan", "agent-server"), catalog.servers().map { it.id })
        compose.onNodeWithContentDescription(tr("Optionen für agent-server", "Options for agent-server")).performScrollTo().performClick()
        compose.onNodeWithText(tr("Entfernen (genutzt von Helper)", "Remove (used by Helper)")).assertIsNotEnabled()
    }

    @Test
    fun agentsCanBeAddedMovedAndRemoved() {
        render(StateRestorationTester(compose))
        fun enterName(value: String) {
            compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement(value)
            compose.onNodeWithText(tr("Übernehmen", "Apply")).performClick()
        }
        tab(tr("Server & Agenten", "Servers & agents"))
        compose.onNodeWithText(tr("Auf agent-server", "On agent-server")).assertExists()
        click(tr("Agent hinzufügen", "Add agent"))
        enterName("Writer")
        compose.onNodeWithText(tr("Kein Server gewählt", "No server selected")).assertExists()
        click(tr("lan verwenden", "Use lan"))
        compose.onNodeWithText(tr("Auf lan", "On lan")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Writer") and hasAnyAncestor(hasTestTag("agents-on-lan"))).assertExists()
        compose.onNode(hasText("Writer") and hasAnyAncestor(hasTestTag("agents-on-agent-server"))).assertDoesNotExist()
        choose("Writer", tr("Agent-ID ändern", "Change agent ID"))
        enterName("writer-agent")
        org.junit.Assert.assertEquals(NetworkAgent("new", "Writer", "lan", "writer-agent"), catalog.agents().last())
        choose("Writer", tr("Entfernen", "Remove"))
        compose.onNodeWithText(tr("Löschen", "Delete")).performClick()
        compose.onNodeWithText("Writer").assertDoesNotExist()
        org.junit.Assert.assertEquals(listOf("agent"), catalog.agents().map { it.id })
    }

    @Test
    fun networkOfferingsAreGroupedUnderTheirConnectionAndAccessHasItsOwnPage() {
        val restoration = StateRestorationTester(compose)
        render(restoration)
        tab(tr("Server & Agenten", "Servers & agents"))
        compose.onNodeWithText(tr("Client-Paketname", "Client package name")).assertDoesNotExist()
        compose.onNodeWithText(tr("Paketname manuell eingeben", "Enter package name manually")).assertDoesNotExist()
        compose.onNodeWithText(tr("Modell in Apps: remote-model", "Model in apps: remote-model")).assertExists()
        compose.onNodeWithText(tr("Auf agent-server", "On agent-server")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Helper") and hasAnyAncestor(hasTestTag("agents-on-agent-server"))).assertExists()
        compose.onNode(hasText("Helper") and hasAnyAncestor(hasTestTag("agents-on-lan"))).assertDoesNotExist()
        click("agent-server")
        click(tr("Modell in Apps anbieten", "Offer model to apps"))
        compose.onNodeWithText(tr("Modell nicht in Apps angeboten", "Model not offered to apps")).assertExists()
        // Hiding the model preserves the independently offered agent and stable IDs.
        org.junit.Assert.assertTrue(catalog.agents().single().enabled)
        org.junit.Assert.assertEquals("agent-server", catalog.agents().single().serverId)
        click("Helper")
        click(tr("Agent in Apps anbieten", "Offer agent to apps"))
        org.junit.Assert.assertFalse(catalog.agents().single().enabled)
        org.junit.Assert.assertEquals("agent", catalog.agents().single().id)
        click(tr("Agent in Apps anbieten", "Offer agent to apps"))
        org.junit.Assert.assertTrue(catalog.agents().single().enabled)
        org.junit.Assert.assertFalse(catalog.servers().single { it.id == "agent-server" }.offered)
        tab(tr("App-Zugriff", "App access"))
        compose.onNodeWithText("Helper").assertDoesNotExist()
        compose.onNodeWithText(tr("Paketname manuell eingeben", "Enter package name manually")).assertExists()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(tr("App-Zugriff", "App access")).assertIsSelected()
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
        var tests = 0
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
            tests++
            if (fail) throw SocketTimeoutException("synthetic timeout")
            return GenerationResult("OK", 0L, 7L, false, id, model)
        }
    }
}

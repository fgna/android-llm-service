package de.fgna.androidllmservice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class SettingsTabsTest {
    private val englishTr: (String, String) -> String = { _, english -> english }

    @Test
    fun exposesExactlyTheThreeRequiredTabsInOrder() {
        assertEquals(
            listOf(SettingsTab.ON_DEVICE, SettingsTab.REMOTE, SettingsTab.APP_ACCESS),
            SettingsTabs.all,
        )
        assertEquals(
            listOf("on-device", "remote", "app-access"),
            SettingsTabs.all.map { it.id },
        )
    }

    @Test
    fun restoresTheSelectedTabFromItsId() {
        for (tab in SettingsTabs.all) {
            assertEquals(tab, SettingsTabs.byId(tab.id))
        }
    }

    @Test
    fun oldAgentsSelectionOpensTheCombinedNetworkSection() {
        assertEquals(SettingsTab.REMOTE, SettingsTabs.byId("agents"))
    }

    @Test
    fun unknownOrMissingTabSelectionFallsBackToOnDevice() {
        assertEquals(SettingsTab.ON_DEVICE, SettingsTabs.byId(null))
        assertEquals(SettingsTab.ON_DEVICE, SettingsTabs.byId(""))
        assertEquals(SettingsTab.ON_DEVICE, SettingsTabs.byId("bogus-tab"))
    }

    @Test
    fun tabTitlesAreAvailableInGermanAndEnglish() {
        assertEquals("Local models", SettingsTab.ON_DEVICE.title(isGerman = false))
        assertEquals("Lokale Modelle", SettingsTab.ON_DEVICE.title(isGerman = true))
        assertEquals("Servers & agents", SettingsTab.REMOTE.title(isGerman = false))
        assertEquals("Server & Agenten", SettingsTab.REMOTE.title(isGerman = true))
        assertEquals("App access", SettingsTab.APP_ACCESS.title(isGerman = false))
        assertEquals("App-Zugriff", SettingsTab.APP_ACCESS.title(isGerman = true))
    }

    @Test
    fun undiscoveredStatesNeverClaimCapabilities() {
        assertEquals(CapabilityDiscovery.NotConfigured, initialCapabilityDiscovery(ready = false))
        assertEquals(CapabilityDiscovery.Untested, initialCapabilityDiscovery(ready = true))
    }

    @Test
    fun connectionTestRecordsOnlyTheCapabilitiesItObserved() {
        assertEquals(
            CapabilityDiscovery.Discovered(listOf("text"), "test-model"),
            capabilityDiscoveredByConnectionTest("test-model"),
        )
    }

    @Test
    fun discoveryFailureIsReportedAsFailureState() {
        val discovery = CapabilityDiscovery.Failed("Connection refused or unreachable")
        assertEquals("Connection refused or unreachable", (discovery as CapabilityDiscovery.Failed).reason)
    }

    @Test
    fun draftsSurviveTabNavigationAndStaySeparatePerProvider() {
        val lanStore = FakeLanStore(baseUrl = "https://remote.example/v1", model = "remote-model")
        val agentsStore = FakeLanStore(baseUrl = "https://agents.example/v1", model = "agents-model")
        val lanProvider = FakeLanEndpoint(lanStore)
        val agentsProvider = FakeLanEndpoint(agentsStore, id = "agent")

        val lanState = LanProviderState.forProvider(lanProvider)
        val agentsState = LanProviderState.forProvider(agentsProvider)

        lanState.url.value = "https://draft.example/v1"
        lanState.model.value = "draft-model"
        lanState.token.value = "draft-bearer-token"
        lanState.fingerprint.value = "draft-fingerprint"

        agentsStore.generateOutcome = Result.failure(SocketTimeoutException("connect timed out"))
        val agentsSession = LanEndpointSession(agentsProvider, agentsState, englishTr)
        runBlocking { agentsSession.runConnectionTest() }

        assertEquals("https://draft.example/v1", lanState.url.value)
        assertEquals("draft-model", lanState.model.value)
        assertEquals("draft-bearer-token", lanState.token.value)
        assertEquals("draft-fingerprint", lanState.fingerprint.value)
        assertEquals(CapabilityDiscovery.NotConfigured, lanState.discovery.value)
        assertEquals("Network timeout", (agentsState.discovery.value as CapabilityDiscovery.Failed).reason)
        assertEquals("Capabilities unknown: Network timeout", capabilityText(agentsState.discovery.value, englishTr))
        assertEquals("https://agents.example/v1", agentsState.url.value)
        assertEquals("", agentsState.token.value)
        assertEquals(0, lanStore.configureCalls)
        assertEquals(emptyList<String>(), lanStore.generateCalls)
    }

    @Test
    fun recreatedScreenReloadsSavedValuesAndNeverRestoresTokenDrafts() {
        val store = FakeLanStore()
        val firstProvider = FakeLanEndpoint(store)
        val firstState = LanProviderState.forProvider(firstProvider)
        val session = LanEndpointSession(firstProvider, firstState, englishTr)

        firstState.url.value = "https://unsaved.example/v1"
        firstState.token.value = "unsaved-draft-token"
        firstState.url.value = "https://saved.example/v1"
        firstState.model.value = "saved-model"
        firstState.fingerprint.value = "saved-fingerprint"
        firstState.token.value = "saved-bearer-token-0123456789abcdef"
        session.save()

        assertTrue(store.token != null)
        assertEquals(CapabilityDiscovery.Untested, firstState.discovery.value)

        firstState.token.value = "second-unsaved-draft-token"

        val recreatedProvider = FakeLanEndpoint(store)
        val recreatedState = LanProviderState.forProvider(recreatedProvider)

        assertEquals("https://saved.example/v1", recreatedState.url.value)
        assertEquals("saved-model", recreatedState.model.value)
        assertEquals("saved-fingerprint", recreatedState.fingerprint.value)
        assertEquals("", recreatedState.token.value)
        assertEquals(CapabilityDiscovery.Untested, recreatedState.discovery.value)
        assertNull(capabilityText(recreatedState.discovery.value, englishTr))
    }

    @Test
    fun theConnectionTestAlsoTriesAPictureIfTurnedOn() {
        val store = FakeLanStore(baseUrl = "https://remote.example/v1", model = "m", token = "stored-bearer-token")
        store.generateOutcome = Result.success(GenerationResult("OK", 0L, 42L, false, "lan", "m"))
        val provider = FakeLanEndpoint(store)
        val session = LanEndpointSession(provider, LanProviderState.forProvider(provider), englishTr)
        fun test() = runBlocking { session.runConnectionTest() }.let { session.status.value }
        assertEquals("Connection works", test())
        provider.images = true
        assertEquals("Connection works · Pictures work", test())
        provider.imageFailure = ProviderException(ProviderErrorCodes.MODEL_CAPABILITY_MISMATCH, "LAN provider returned HTTP 500")
        assertTrue(test().startsWith("Connection works\nPictures do not work: "))
        assertTrue(session.state.discovery.value is CapabilityDiscovery.Discovered)
    }

    @Test
    fun successfulConnectionTestPublishesDiscoveredCapabilities() {
        val store = FakeLanStore(baseUrl = "https://remote.example/v1", model = "remote-model", token = "stored-bearer-token")
        val provider = FakeLanEndpoint(store)
        val state = LanProviderState.forProvider(provider)
        val session = LanEndpointSession(provider, state, englishTr)
        assertEquals(CapabilityDiscovery.Untested, state.discovery.value)
        assertNull(capabilityText(state.discovery.value, englishTr))

        runBlocking {
            store.generateOutcome = Result.failure(SocketTimeoutException("connect timed out"))
            session.runConnectionTest()
            assertEquals("Network timeout", (state.discovery.value as CapabilityDiscovery.Failed).reason)
            assertTrue(session.status.value.startsWith("No connection: Network timeout"))
            assertFalse(session.busy.value)

            store.generateOutcome = Result.success(
                GenerationResult(
                    text = "OK",
                    initializationMillis = 0L,
                    generationMillis = 42L,
                    coldStart = false,
                    providerId = provider.id,
                    modelName = "remote-model",
                ),
            )
            session.runConnectionTest()
            assertEquals(CapabilityDiscovery.Discovered(listOf("text"), "remote-model"), state.discovery.value)
            assertTrue(session.status.value.startsWith("Connection works"))
            assertFalse(session.busy.value)

            assertEquals("Capabilities: text", capabilityText(state.discovery.value, englishTr))
        }
        assertEquals(listOf("Reply with OK.", "Reply with OK."), store.generateCalls)
    }

    @Test
    fun savingEndpointSettingsInvalidatesPreviouslyDiscoveredCapabilities() {
        val store = FakeLanStore(baseUrl = "https://remote.example/v1", model = "remote-model", token = "stored-bearer-token")
        val provider = FakeLanEndpoint(store)
        val state = LanProviderState.forProvider(provider)
        val session = LanEndpointSession(provider, state, englishTr)

        runBlocking {
            store.generateOutcome = Result.success(GenerationResult("OK", 0L, 7L, false, provider.id, "remote-model"))
            session.runConnectionTest()
        }
        assertEquals(CapabilityDiscovery.Discovered(listOf("text"), "remote-model"), state.discovery.value)

        state.url.value = "https://other.example/v1"
        state.model.value = "other-model"
        state.token.value = "replacement-bearer-token-0123456789"
        session.save()

        assertEquals("https://other.example/v1", store.baseUrl)
        assertEquals("other-model", store.model)
        assertEquals("", state.token.value)
        assertTrue(session.tokenSaved.value)
        assertEquals(CapabilityDiscovery.Untested, state.discovery.value)
        assertNull(capabilityText(state.discovery.value, englishTr))
        assertEquals("Saved", session.status.value)
        assertFalse(session.failed.value)
    }

    @Test
    fun failedSaveKeepsDraftsAndDiscoveryUntouched() {
        val store = FakeLanStore(baseUrl = "https://remote.example/v1", model = "remote-model", token = "stored-bearer-token")
        val provider = FakeLanEndpoint(store)
        val state = LanProviderState.forProvider(provider)
        val session = LanEndpointSession(provider, state, englishTr)

        runBlocking {
            store.generateOutcome = Result.success(GenerationResult("OK", 0L, 7L, false, provider.id, "remote-model"))
            session.runConnectionTest()
        }
        val discovered = state.discovery.value

        store.failConfigure = true
        state.url.value = "https://broken.example/v1"
        state.token.value = "draft-token"
        session.save()

        assertEquals(discovered, state.discovery.value)
        assertEquals("https://broken.example/v1", state.url.value)
        assertEquals("draft-token", state.token.value)
        assertEquals("Not saved: Configuration could not be saved.", session.status.value)
        assertTrue(session.failed.value)
        assertEquals("https://remote.example/v1", store.baseUrl)
        assertEquals("remote-model", store.model)
    }

    @Test
    fun capabilityTextSaysOnlyWhatTheTestFound() {
        assertNull(capabilityText(CapabilityDiscovery.NotConfigured, englishTr))
        assertNull(capabilityText(CapabilityDiscovery.Untested, englishTr))
        assertEquals("Capabilities: text, image", capabilityText(CapabilityDiscovery.Discovered(listOf("text", "image"), "llama-3"), englishTr))
        val failed = CapabilityDiscovery.Failed("Network timeout")
        assertEquals("Capabilities unknown: Network timeout", capabilityText(failed, englishTr))
        assertEquals("Fähigkeiten unbekannt: Zeitüberschreitung", capabilityText(failed) { german, _ -> german })
        assertEquals("HTTP 500", diagnosticText("HTTP 500") { german, _ -> german }) // Without translation, the diagnostic itself.
    }
}

internal class FakeLanStore(
    var baseUrl: String = "",
    var model: String = "",
    var fingerprint: String = "",
    var token: String? = null,
) {
    var configureCalls = 0
    var failConfigure = false
    var generateOutcome: Result<GenerationResult> = Result.failure(
        ProviderException(ProviderErrorCodes.PROVIDER_NOT_READY, "LAN provider requires HTTPS and owner-configured credentials."),
    )
    val generateCalls = mutableListOf<String>()

    val ready: Boolean
        get() = baseUrl.startsWith("https://") && model.isNotBlank() && token != null
}

internal class FakeLanEndpoint(
    private val store: FakeLanStore,
    override val id: String = ProviderIds.LAN,
) : LanEndpointProvider {
    override var temperature: Double? = null
    override var thinking = true
    override var images = false
    var imageFailure: Exception? = null
    override suspend fun checkImages() { imageFailure?.let { throw it } }
    override fun savedBaseUrl(): String = store.baseUrl
    override fun savedFingerprint(): String = store.fingerprint
    override fun hasSavedToken(): Boolean = store.token != null

    override fun profile(): ProviderProfile = ProviderProfile(
        id = id,
        label = id,
        modelName = store.model,
        ready = store.ready,
        supportsImage = false,
    )

    override fun configure(baseUrl: String, model: String, token: String, fingerprint: String, confirmCertificateChange: Boolean) {
        store.configureCalls += 1
        if (store.failConfigure) throw ProviderException("CONFIGURATION_FAILURE", "Configuration could not be saved.")
        store.baseUrl = baseUrl
        store.model = model
        store.fingerprint = fingerprint
        if (token.isNotEmpty()) store.token = token
    }

    override suspend fun generate(prompt: String): GenerationResult {
        store.generateCalls += prompt
        return store.generateOutcome.getOrThrow()
    }
}
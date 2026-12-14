package de.fgna.androidllmservice

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTabsTest {
    @Test
    fun exposesExactlyTheThreeRequiredTabsInOrder() {
        assertEquals(
            listOf(SettingsTab.ON_DEVICE, SettingsTab.REMOTE, SettingsTab.AGENTS),
            SettingsTabs.all,
        )
        assertEquals(
            listOf("on-device", "remote", "agents"),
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
    fun unknownOrMissingTabSelectionFallsBackToOnDevice() {
        assertEquals(SettingsTab.ON_DEVICE, SettingsTabs.byId(null))
        assertEquals(SettingsTab.ON_DEVICE, SettingsTabs.byId(""))
        assertEquals(SettingsTab.ON_DEVICE, SettingsTabs.byId("bogus-tab"))
    }

    @Test
    fun tabTitlesAreAvailableInGermanAndEnglish() {
        assertEquals("On-device", SettingsTab.ON_DEVICE.title(isGerman = false))
        assertEquals("Auf Gerät", SettingsTab.ON_DEVICE.title(isGerman = true))
        assertEquals("Remote", SettingsTab.REMOTE.title(isGerman = false))
        assertEquals("Remote", SettingsTab.REMOTE.title(isGerman = true))
        assertEquals("Agents", SettingsTab.AGENTS.title(isGerman = false))
        assertEquals("Agents", SettingsTab.AGENTS.title(isGerman = true))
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
        val remote = LanProviderState.forSavedValues("https://remote.example/v1", "remote-model", "", ready = false)
        val agents = LanProviderState.forSavedValues("https://agents.example/v1", "agents-model", "", ready = false)

        remote.url.value = "https://draft.example/v1"
        remote.token.value = "draft-token"
        remote.discovery.value = CapabilityDiscovery.Failed("Network timeout")
        agents.url.value = "https://other.example/v1"

        assertEquals("https://draft.example/v1", remote.url.value)
        assertEquals("draft-token", remote.token.value)
        assertEquals("Network timeout", (remote.discovery.value as CapabilityDiscovery.Failed).reason)
        assertEquals("https://other.example/v1", agents.url.value)
        assertEquals("", agents.token.value)
        assertEquals(CapabilityDiscovery.NotConfigured, agents.discovery.value)
    }

    @Test
    fun recreatedScreenReloadsSavedValuesAndNeverRestoresTokenDrafts() {
        val first = LanProviderState.forSavedValues("https://saved.example/v1", "saved-model", "fingerprint", ready = true)
        first.url.value = "https://unsaved.example/v1"
        first.model.value = "unsaved-model"
        first.fingerprint.value = "unsaved-fingerprint"
        first.token.value = "secret-token"

        val recreated = LanProviderState.forSavedValues("https://saved.example/v1", "saved-model", "fingerprint", ready = true)
        assertEquals("https://saved.example/v1", recreated.url.value)
        assertEquals("saved-model", recreated.model.value)
        assertEquals("fingerprint", recreated.fingerprint.value)
        assertEquals("", recreated.token.value)
        assertEquals(CapabilityDiscovery.Untested, recreated.discovery.value)
    }
}
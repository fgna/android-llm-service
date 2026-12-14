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
    fun agentCapabilitiesFollowTheProviderProfile() {
        assertEquals(
            listOf("text"),
            supportedCapabilityNames(profile(supportsText = true, supportsImage = false)),
        )
        assertEquals(
            listOf("text", "image"),
            supportedCapabilityNames(profile(supportsText = true, supportsImage = true)),
        )
        assertEquals(
            emptyList<String>(),
            supportedCapabilityNames(profile(supportsText = false, supportsImage = false)),
        )
    }

    private fun profile(supportsText: Boolean, supportsImage: Boolean) = ProviderProfile(
        id = "agent",
        label = "Pydantic AI · GitHub",
        modelName = "test-model",
        ready = true,
        supportsText = supportsText,
        supportsImage = supportsImage,
    )
}
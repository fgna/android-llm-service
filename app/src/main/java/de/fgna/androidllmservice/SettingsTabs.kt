package de.fgna.androidllmservice

internal enum class SettingsTab(val id: String) {
    ON_DEVICE("on-device"),
    REMOTE("remote"),
    AGENTS("agents"),
    ;

    fun title(isGerman: Boolean): String = when (this) {
        ON_DEVICE -> if (isGerman) "Auf Gerät" else "On-device"
        REMOTE -> "Remote"
        AGENTS -> "Agents"
    }
}

internal object SettingsTabs {
    val all: List<SettingsTab> = listOf(
        SettingsTab.ON_DEVICE,
        SettingsTab.REMOTE,
        SettingsTab.AGENTS,
    )

    fun byId(id: String?): SettingsTab = all.firstOrNull { it.id == id } ?: SettingsTab.ON_DEVICE
}
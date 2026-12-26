package de.fgna.androidllmservice

internal enum class SettingsTab(val id: String) {
    ON_DEVICE("on-device"),
    REMOTE("remote"),
    AGENTS("agents"),
    ;

    fun title(isGerman: Boolean): String = when (this) {
        ON_DEVICE -> if (isGerman) "Handy" else "Phone"
        REMOTE -> if (isGerman) "Server" else "Servers"
        AGENTS -> if (isGerman) "Agenten" else "Agents"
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

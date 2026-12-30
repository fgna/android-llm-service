package de.fgna.androidllmservice

internal enum class SettingsTab(val id: String) {
    ON_DEVICE("on-device"),
    REMOTE("remote"),
    APP_ACCESS("app-access"),
    ;

    fun title(isGerman: Boolean): String = when (this) {
        ON_DEVICE -> if (isGerman) "Lokale Modelle" else "Local models"
        REMOTE -> if (isGerman) "Server & Agenten" else "Servers & agents"
        APP_ACCESS -> if (isGerman) "App-Zugriff" else "App access"
    }
}

internal object SettingsTabs {
    val all: List<SettingsTab> = listOf(
        SettingsTab.ON_DEVICE,
        SettingsTab.REMOTE,
        SettingsTab.APP_ACCESS,
    )

    fun byId(id: String?): SettingsTab =
        if (id == "agents") SettingsTab.REMOTE else all.firstOrNull { it.id == id } ?: SettingsTab.ON_DEVICE
}

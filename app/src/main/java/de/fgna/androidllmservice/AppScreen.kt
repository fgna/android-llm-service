package de.fgna.androidllmservice

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

@Composable
internal fun AppScreen(
    onDevice: OnDeviceViewModel,
    networkGrant: NetworkClientGrant,
    servers: ServerCatalog,
) {
    val isGerman = LocalConfiguration.current.locales[0].language == "de"
    fun tr(de: String, en: String): String = if (isGerman) de else en

    var showHelp by rememberSaveable { mutableStateOf(false) }
    var selectedTabId by rememberSaveable { mutableStateOf(SettingsTab.ON_DEVICE.id) }
    val selectedTab = SettingsTabs.byId(selectedTabId)
    val network = remember(servers) { NetworkSettingsState(servers) }
    BackHandler(enabled = showHelp) { showHelp = false }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (showHelp) tr("Hilfe", "Help") else "Android LLM Service", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                        TextButton(onClick = { showHelp = !showHelp }) {
                            Text(if (showHelp) tr("Zurück", "Back") else tr("Hilfe", "Help"))
                        }
                    }
                    if (!showHelp) TabRow(SettingsTabs.all.indexOf(selectedTab), containerColor = MaterialTheme.colorScheme.surface) {
                        SettingsTabs.all.forEach { tab ->
                            Tab(
                                selected = tab == selectedTab,
                                onClick = { selectedTabId = tab.id },
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                text = { Text(tab.title(isGerman)) },
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        // Each page starts at its top.
        key(selectedTab, showHelp) {
            Column(
                Modifier.fillMaxSize().padding(innerPadding).imePadding().verticalScroll(rememberScrollState()).padding(12.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                when {
                    showHelp -> GuideScreen(::tr)
                    selectedTab == SettingsTab.ON_DEVICE -> OnDeviceTab(onDevice, ::tr)
                    selectedTab == SettingsTab.APP_ACCESS -> NetworkAccessCard(networkGrant, ::tr)
                    else -> {
                        Hint(tr("Verbindungen speichern Adresse und Zugangsdaten. Darunter siehst du die angebotenen Modelle und die Agenten auf diesem Server.",
                            "Connections store the address and credentials. Each connection shows its model offering and the agents hosted on that server."))
                        ServersCard(network, ::tr)
                        AgentsCard(network, onAppAccess = { selectedTabId = SettingsTab.APP_ACCESS.id }, tr = ::tr)
                    }
                }
            }
        }
    }
}

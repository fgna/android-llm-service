package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmContextStrip
import de.fgna.androidllmservice.ui.LlmHairlineSurface
import de.fgna.androidllmservice.ui.LlmIndicatorState
import de.fgna.androidllmservice.ui.LlmSectionLabel

@Composable
internal fun AppScreen(
    onDevice: OnDeviceViewModel,
    networkGrant: NetworkClientGrant,
    lanProvider: LanEndpointProvider,
    agentProvider: LanEndpointProvider,
) {
    val isGerman = LocalConfiguration.current.locales[0].language == "de"
    fun tr(de: String, en: String): String = if (isGerman) de else en

    var showHelp by rememberSaveable { mutableStateOf(false) }
    var networkGranted by remember { mutableStateOf(networkGrant.isGranted()) }
    var grantError by remember { mutableStateOf(false) }
    var selectedTabId by rememberSaveable { mutableStateOf(SettingsTab.ON_DEVICE.id) }
    val selectedTab = SettingsTabs.byId(selectedTabId)
    val lanState = remember(lanProvider) { LanProviderState.forProvider(lanProvider) }
    val agentState = remember(agentProvider) { LanProviderState.forProvider(agentProvider) }

    val headerState = when {
        onDevice.failed -> LlmIndicatorState.Warning
        !onDevice.busy && onDevice.current != null -> LlmIndicatorState.Positive
        else -> LlmIndicatorState.Neutral
    }
    val headerLabel = when {
        onDevice.failed -> tr("Fehler", "Error")
        onDevice.busy -> onDevice.status(::tr)
        onDevice.current != null -> tr("Modell bereit", "Model ready")
        else -> tr("Kein Modell", "No model")
    }

    val onToggleNetworkGrant: () -> Unit = {
        if (networkGranted) {
            networkGrant.revoke()
            grantError = false
        } else {
            grantError = !networkGrant.grant()
        }
        networkGranted = networkGrant.isGranted()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Android LLM Service", style = MaterialTheme.typography.titleLarge)
                            LlmContextStrip(headerLabel, state = headerState)
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { showHelp = !showHelp }) {
                            Text(if (showHelp) tr("Zurück", "Back") else tr("Hilfe", "Help"))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            TabRow(selectedTabIndex = SettingsTabs.all.indexOf(selectedTab)) {
                SettingsTabs.all.forEach { tab ->
                    Tab(
                        selected = tab == selectedTab,
                        onClick = {
                            selectedTabId = tab.id
                            showHelp = false
                        },
                        text = { Text(tab.title(isGerman)) },
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showHelp) {
                    GuideScreen(::tr)
                } else {
                    when (selectedTab) {
                        SettingsTab.ON_DEVICE -> OnDeviceTab(onDevice, ::tr)

                        SettingsTab.REMOTE -> {
                            LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    LlmSectionLabel(tr("Direktes LAN-Modell", "Direct LAN model"))
                                    LanSettings(lanProvider, lanState, ::tr)
                                }
                            }
                            NetworkAccessCard(networkGranted, grantError, onToggleNetworkGrant, ::tr)
                        }

                        SettingsTab.AGENTS -> {
                            LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    LlmSectionLabel("Pydantic AI")
                                    LanSettings(agentProvider, agentState, ::tr)
                                }
                            }
                            AgentCapabilities(agentState, ::tr)
                            NetworkAccessCard(networkGranted, grantError, onToggleNetworkGrant, ::tr)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkAccessCard(
    networkGranted: Boolean,
    grantError: Boolean,
    onToggle: () -> Unit,
    tr: (String, String) -> String,
) {
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            LlmSectionLabel(tr("Netzwerkzugriff", "Network access"))
            Text(tr("LocalChat darf Prompts an die konfigurierten Netzwerkserver senden.", "LocalChat may send prompts to the configured network servers."))
            OutlinedButton(onClick = onToggle) {
                Text(if (networkGranted) tr("LocalChat sperren", "Revoke LocalChat") else tr("LocalChat erlauben", "Allow LocalChat"))
            }
            if (grantError) Text(tr("LocalChat nicht installiert oder Signatur nicht verfügbar.", "LocalChat not installed or signing identity unavailable."))
        }
    }
}

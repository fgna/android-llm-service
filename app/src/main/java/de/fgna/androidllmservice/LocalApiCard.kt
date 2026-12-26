package de.fgna.androidllmservice

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun LocalApiCard(tr: (String, String) -> String) {
    val context = LocalContext.current
    val store = remember(context) { LocalApiStore(context) }
    val status by LocalApiService.status.collectAsState()
    var config by remember { mutableStateOf(store.load()) }
    var port by remember { mutableStateOf(config.port.toString()) }
    // The notification action can disable the API while this screen is open.
    LaunchedEffect(status) { config = store.load() }

    fun change(update: LocalApiStore.() -> Unit) {
        store.update()
        config = store.load()
        LocalApiService.apply(context)
    }
    // Android runs the foreground service without this permission; only its notification is hidden.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val validPort = port.toIntOrNull()?.takeIf { it in 1024..65535 }

    TabCard(tr("Lokale HTTP-API", "Local HTTP API")) {
        SwitchRow(tr("Für andere Programme öffnen", "Open to other programs"), config.enabled) { enabled ->
            if (enabled && Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            change { setEnabled(enabled) }
        }
        when (val current = status) {
            is LocalApiStatus.Running -> SelectionContainer {
                Text("http://${if (current.config.exposesLan) tr("<IP des Handys>", "<phone IP>") else "127.0.0.1"}:${current.config.port}/v1", style = MaterialTheme.typography.bodyLarge)
            }
            is LocalApiStatus.Failed -> Hint(tr("Start fehlgeschlagen", "Could not start") + ": " + current.reason, error = true)
            LocalApiStatus.Stopped -> Unit
        }
        if (config.enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(tr("Token kopieren", "Copy token")) { copyToken(context, config.authToken) }
                SecondaryButton(tr("Neuer Token", "New token")) { change { rotateToken() } }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    port,
                    { port = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Port") },
                    singleLine = true,
                    isError = validPort == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                SecondaryButton(tr("Übernehmen", "Apply"), enabled = validPort != null && validPort != config.port) { validPort?.let { change { setPort(it) } } }
            }
            SwitchRow(tr("Im lokalen Netzwerk erreichbar", "Reachable from the local network"), config.exposesLan) { change { setLanExposed(it) } }
            if (config.exposesLan) Hint(tr("Unverschlüsselt: Andere im Netzwerk können mitlesen.", "Unencrypted: others on the network can read along."), error = true)
        }
    }
}

private fun copyToken(context: Context, token: String) {
    val clip = ClipData.newPlainText("API token", token)
    // Keeps the token out of the clipboard preview on Android 13 and newer.
    clip.description.extras = PersistableBundle().apply {
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

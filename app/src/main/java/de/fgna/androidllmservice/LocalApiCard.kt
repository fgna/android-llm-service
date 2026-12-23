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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmHairlineSurface
import de.fgna.androidllmservice.ui.LlmSectionLabel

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

    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LlmSectionLabel(tr("Lokale HTTP-API", "Local HTTP API"))
            Text(
                tr(
                    "OpenAI-kompatibler Zugriff auf das Gerätemodell für Apps ohne Binder, z. B. Termux. Jede Anfrage braucht den Token.",
                    "OpenAI-compatible access to the on-device model for apps without Binder, e.g. Termux. Every request needs the token.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToggleRow(tr("API aktivieren", "Enable API"), config.enabled) { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                change { setEnabled(enabled) }
            }
            when (val current = status) {
                is LocalApiStatus.Running -> Text(
                    "http://${if (current.config.exposesLan) tr("<Geräte-IP>", "<device IP>") else "127.0.0.1"}:${current.config.port}/v1",
                    style = MaterialTheme.typography.bodyMedium,
                )
                is LocalApiStatus.Failed -> Text(
                    tr("Start fehlgeschlagen", "Could not start") + ": " + current.reason,
                    color = MaterialTheme.colorScheme.error,
                )
                LocalApiStatus.Stopped -> Unit
            }
            if (config.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { copyToken(context, config.authToken) }) { Text(tr("Token kopieren", "Copy token")) }
                    OutlinedButton(onClick = { change { rotateToken() } }) { Text(tr("Neuer Token", "New token")) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        port,
                        { port = it.filter(Char::isDigit).take(5) },
                        modifier = Modifier.weight(1f),
                        label = { Text("Port") },
                        singleLine = true,
                        isError = validPort == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    OutlinedButton(
                        enabled = validPort != null && validPort != config.port,
                        onClick = { validPort?.let { change { setPort(it) } } },
                    ) { Text(tr("Übernehmen", "Apply")) }
                }
                ToggleRow(tr("Im lokalen Netzwerk erreichbar", "Reachable from the local network"), config.exposesLan) {
                    change { setLanExposed(it) }
                }
                if (config.exposesLan) Text(
                    tr(
                        "Unverschlüsselt: Andere im selben Netzwerk können Prompts und Token mitlesen. Nur in vertrauenswürdigen Netzen verwenden.",
                        "Unencrypted: others on the same network can read prompts and the token. Use trusted networks only.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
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

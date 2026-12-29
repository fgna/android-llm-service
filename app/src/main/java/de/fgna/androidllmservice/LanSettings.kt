package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The form of one server. [advanced] comes below the settings that are needed rarely. */
@Composable
internal fun LanSettings(provider: LanEndpointProvider, state: LanProviderState, tr: Tr, onSaved: () -> Unit = {}, allowPromptTest: Boolean = true, advanced: @Composable () -> Unit = {}) {
    var url by state.url
    var model by state.model
    var fingerprint by state.fingerprint
    var token by state.token
    var temperature by state.temperature
    var showAdvanced by remember(provider.id) { mutableStateOf(false) }
    val session = remember(provider.id) { LanEndpointSession(provider, state, tr) }
    val scope = rememberCoroutineScope()
    fun saveAndTest(save: () -> Unit) {
        save()
        onSaved()
        if (allowPromptTest && session.pendingCertificate.value == null && !session.failed.value) scope.launch { session.runConnectionTest() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val field = Modifier.fillMaxWidth()
        OutlinedTextField(url, { url = it }, field, label = { Text(tr("Adresse", "Address")) }, placeholder = { Text("https://") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(token, { token = it }, field, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            label = { Text(if (session.tokenSaved.value && token.isEmpty()) tr("Token (gespeichert)", "Token (saved)") else "Token") })
        OutlinedTextField(model, { model = it }, field, label = { Text(tr("Modell", "Model")) }, singleLine = true)
        SwitchRow(tr("Nachdenken", "Thinking"), state.thinking.value) { state.thinking.value = it }
        SwitchRow(tr("Bilder", "Pictures"), state.images.value) { state.images.value = it }
        EntryHeader(showAdvanced || !state.temperatureValid, tr, onClick = { showAdvanced = !showAdvanced }) { Text(tr("Erweitert", "Advanced"), style = MaterialTheme.typography.bodyLarge) }
        if (showAdvanced || !state.temperatureValid) {
            OutlinedTextField(temperature, { temperature = it }, field, label = { Text(tr("Temperatur (0 bis 2)", "Temperature (0 to 2)")) }, singleLine = true,
                isError = !state.temperatureValid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(fingerprint, { fingerprint = it }, field, label = { Text(tr("Zertifikat-Fingerabdruck (SHA-256)", "Certificate fingerprint (SHA-256)")) })
            advanced()
        }
        // One button: whatever was changed is saved first, because the test uses only saved settings.
        val test = allowPromptTest && session.ready.value && !session.unsaved
        Button(
            modifier = field,
            enabled = !session.busy.value && (test || state.temperatureValid && url.isNotBlank() && model.isNotBlank() && (token.isNotBlank() || session.tokenSaved.value)),
            onClick = { if (test) scope.launch { session.runConnectionTest() } else saveAndTest(session::save) },
        ) { Text(if (!allowPromptTest) tr("Verbindung speichern", "Save connection") else if (test) tr("Verbindung testen", "Test connection") else tr("Speichern und testen", "Save and test")) }
        if (session.status.value.isNotEmpty() && (session.failed.value || !session.unsaved)) Hint(session.status.value, error = session.failed.value)
    }
    session.pendingCertificate.value?.let { change ->
        fun shown(fingerprint: String) = if (fingerprint.isEmpty()) tr("(keiner, Systemzertifikate)", "(none, system certificates)")
            else fingerprint.uppercase().chunked(2).joinToString(":")
        AlertDialog(
            onDismissRequest = { session.dismissCertificate() },
            title = { Text(tr("Neues Zertifikat bestätigen", "Confirm new certificate")) },
            text = {
                Text(
                    tr("Dein Token geht künftig an einen Server mit diesem Zertifikat. Vergleiche den Fingerabdruck.",
                        "Your token will be sent to a server with this certificate. Compare the fingerprint.") + "\n\n" + tr("Neu", "New") + ":\n" + shown(change.next) + "\n\n" + tr("Bisher", "Previous") + ":\n" + shown(change.previous),
                )
            },
            confirmButton = { TextButton(onClick = { saveAndTest(session::confirmCertificate) }) { Text(tr("Bestätigen", "Confirm")) } },
            dismissButton = { TextButton(onClick = { session.dismissCertificate() }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
}

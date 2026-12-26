package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmCompactMeta
import de.fgna.androidllmservice.ui.LlmHairlineSurface
import de.fgna.androidllmservice.ui.LlmSectionLabel
import kotlinx.coroutines.launch

internal class LanEndpointSession(
    private val provider: LanEndpointProvider,
    val state: LanProviderState,
    private val tr: (String, String) -> String,
) {
    val tokenSaved = mutableStateOf(provider.hasSavedToken())
    val ready = mutableStateOf(provider.profile().ready)
    val status = mutableStateOf("")
    val busy = mutableStateOf(false)

    /** Set while a changed certificate waits for the owner's confirmation. Nothing is saved until then. */
    val pendingCertificate = mutableStateOf<CertificateChange?>(null)

    val unsaved: Boolean get() = state.differsFromSaved(provider)

    fun save() {
        val change = state.certificateChange(provider)
        // An unparsable fingerprint goes straight to configure(), which reports the input error.
        if (change != null && (change.next.isEmpty() || runCatching { normalizeCertificateFingerprint(change.next) }.isSuccess)) {
            pendingCertificate.value = change
        } else {
            store(confirmCertificateChange = false)
        }
    }

    fun confirmCertificate() {
        val confirmed = pendingCertificate.value ?: return
        pendingCertificate.value = null
        store(confirmCertificateChange = confirmed == state.certificateChange(provider))
    }

    fun dismissCertificate() {
        pendingCertificate.value = null
    }

    private fun store(confirmCertificateChange: Boolean) {
        val result = runCatching {
            provider.configure(state.url.value.trim(), state.model.value.trim(), state.token.value.trim(), state.fingerprint.value.trim(), confirmCertificateChange)
            provider.temperature = parseTemperature(state.temperature.value)
            provider.thinking = state.thinking.value
            provider.images = state.images.value
        }
        if (result.isSuccess) {
            state.url.value = provider.savedBaseUrl()
            state.model.value = provider.profile().modelName
            state.fingerprint.value = provider.savedFingerprint()
            state.temperature.value = provider.temperature?.toString().orEmpty()
            state.token.value = ""
            tokenSaved.value = provider.hasSavedToken()
            state.discovery.value = initialCapabilityDiscovery(provider.profile().ready)
        }
        ready.value = provider.profile().ready
        status.value = if (result.isSuccess) tr("Gespeichert", "Saved") else tr("Konfiguration fehlgeschlagen", "Configuration failed") + ": " + configurationDiagnostic(result.exceptionOrNull()!!)
    }

    suspend fun runConnectionTest() {
        busy.value = true
        try {
            val result = provider.generate("Reply with OK.")
            status.value = tr("Test erfolgreich", "Test passed") + " (" + result.generationMillis + " ms)"
            state.discovery.value = capabilityDiscoveredByConnectionTest(result.modelName)
            if (provider.images) try {
                provider.checkImages()
                status.value += " · " + tr("Bilder gehen", "Pictures work")
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                status.value += "\n" + tr("Bilder gehen nicht", "Pictures do not work") + ": " + lanDiagnostic(failure)
            }
            // The connection itself works; only the list of capabilities can still be missing.
            state.discovery.value = try {
                capabilityDiscoveredByConnectionTest(result.modelName, provider.extraCapabilities())
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                CapabilityDiscovery.Failed(lanDiagnostic(failure))
            }
        } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (failure: Exception) {
            status.value = tr("Verbindungstest fehlgeschlagen", "Connection test failed") + ": " + lanDiagnostic(failure)
            state.discovery.value = CapabilityDiscovery.Failed(lanDiagnostic(failure))
        } finally {
            busy.value = false
        }
    }
}

internal data class CapabilityDiscoveryDisplay(val modelName: String?, val lines: List<String>)

internal fun capabilityDiscoveryDisplay(discovery: CapabilityDiscovery, tr: (String, String) -> String): CapabilityDiscoveryDisplay =
    when (discovery) {
        CapabilityDiscovery.NotConfigured -> CapabilityDiscoveryDisplay(
            modelName = null,
            lines = listOf(
                tr(
                    "Nicht konfiguriert. Fähigkeiten werden durch den Verbindungstest erkannt.",
                    "Not configured. Capabilities are discovered by the connection test.",
                ),
            ),
        )
        CapabilityDiscovery.Untested -> CapabilityDiscoveryDisplay(
            modelName = null,
            lines = listOf(
                tr(
                    "Noch nicht erkannt. Teste die Verbindung, um Fähigkeiten zu erkennen.",
                    "Not discovered yet. Test the connection to discover capabilities.",
                ),
            ),
        )
        is CapabilityDiscovery.Discovered -> CapabilityDiscoveryDisplay(
            modelName = discovery.modelName.ifBlank { tr("(automatisch)", "(auto)") },
            lines = listOf(tr("Fähigkeiten", "Capabilities") + ": " + discovery.capabilities.joinToString(", ")),
        )
        is CapabilityDiscovery.Failed -> CapabilityDiscoveryDisplay(
            modelName = null,
            lines = listOf(
                tr("Fähigkeitserkennung fehlgeschlagen", "Capability discovery failed") + ": " + discovery.reason,
            ),
        )
    }

@Composable
internal fun LanSettings(provider: LanEndpointProvider, state: LanProviderState, tr: (String, String) -> String, onSaved: () -> Unit = {}) {
    var url by state.url
    var model by state.model
    var fingerprint by state.fingerprint
    var token by state.token
    var temperature by state.temperature
    val session = remember(provider.id) { LanEndpointSession(provider, state, tr) }
    val scope = rememberCoroutineScope()
    Column {
        Text(if (session.ready.value) tr("Netzwerkprofil konfiguriert", "Network profile configured") else tr("Nicht konfiguriert", "Not configured"))
        OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS URL") }, singleLine = true)
        OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text(tr("Modell-ID", "Model ID")) }, singleLine = true)
        OutlinedTextField(token, { token = it }, modifier = Modifier.fillMaxWidth(), label = { Text(if (session.tokenSaved.value && token.isEmpty()) "Bearer token · ********" else "Bearer token") }, supportingText = { if (session.tokenSaved.value) Text(tr("Verschlüsselt gespeichert. Leer lassen zum Behalten; bei neuer URL erneut eingeben.", "Saved encrypted. Leave blank to keep; re-enter for a new URL.")) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(fingerprint, { fingerprint = it }, modifier = Modifier.fillMaxWidth(), label = { Text("SHA-256 certificate fingerprint") }, supportingText = { Text(tr("Optional für private Zertifikate; aus vertrauenswürdiger Quelle übernehmen.", "Optional for private certificates; copy from a trusted source.")) })
        OutlinedTextField(
            temperature, { temperature = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("Temperatur (0 bis 2)", "Temperature (0 to 2)")) },
            isError = !state.temperatureValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = { Text(tr("Niedrig: gleichmäßiger, hoch: freier. Leer: Einstellung des Servers. Gilt nicht für Agenten.",
                "Low: more consistent, high: more varied. Empty: the server's setting. Does not apply to agents.")) },
        )
        Choice(state.thinking, tr("Nachdenken", "Thinking"), tr("Aus: schnellere Antworten, bei schwierigen Fragen oft schlechtere. Gilt nicht für Agenten.",
            "Off: faster answers, often weaker on hard questions. Does not apply to agents."))
        Choice(state.images, tr("Bilder", "Pictures"), tr("Nur einschalten, wenn das Modell Bilder versteht. Der Verbindungstest prüft es. Gilt nicht für Agenten.",
            "Only turn on if the model understands pictures. The connection test checks it. Does not apply to agents."))
        Button(enabled = !session.busy.value && state.temperatureValid && url.isNotBlank() && model.isNotBlank() && (token.isNotBlank() || session.tokenSaved.value), onClick = { session.save(); onSaved() }) { Text(tr("Speichern", "Save")) }
        if (session.unsaved && session.ready.value) {
            Text(
                tr("Nicht gespeicherte Änderungen. Der Test nutzt nur gespeicherte Einstellungen.", "Unsaved changes. The test only uses saved settings."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(enabled = session.ready.value && !session.busy.value && !session.unsaved, onClick = { scope.launch { session.runConnectionTest() } }) { Text(tr("Verbindung testen", "Test connection")) }
        if (session.status.value.isNotBlank()) Text(session.status.value)
    }
    session.pendingCertificate.value?.let { change ->
        fun shown(fingerprint: String) = if (fingerprint.isEmpty()) tr("(keiner, Systemzertifikate)", "(none, system certificates)")
            else fingerprint.uppercase().chunked(2).joinToString(":")
        AlertDialog(
            onDismissRequest = { session.dismissCertificate() },
            title = { Text(tr("Neues Zertifikat bestätigen", "Confirm new certificate")) },
            text = {
                Text(
                    tr(
                        "Der gespeicherte Token wird künftig an einen Server mit diesem Zertifikat gesendet. Vergleiche den Fingerabdruck mit einer vertrauenswürdigen Quelle.",
                        "The saved token will be sent to a server using this certificate. Compare the fingerprint with a trusted source.",
                    ) + "\n\n" + tr("Neu", "New") + ":\n" + shown(change.next) + "\n\n" + tr("Bisher", "Previous") + ":\n" + shown(change.previous),
                )
            },
            confirmButton = { TextButton(onClick = { session.confirmCertificate(); onSaved() }) { Text(tr("Bestätigen", "Confirm")) } },
            dismissButton = { TextButton(onClick = { session.dismissCertificate() }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
}

@Composable
private fun Choice(state: MutableState<Boolean>, title: String, hint: String) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(state.value, role = Role.Switch) { state.value = it }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Hint(hint)
        }
        Switch(checked = state.value, onCheckedChange = null)
    }
}

@Composable
internal fun AgentCapabilities(state: LanProviderState, tr: (String, String) -> String) {
    val display = capabilityDiscoveryDisplay(state.discovery.value, tr)
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LlmSectionLabel(tr("Erkannte Fähigkeiten", "Discovered capabilities"))
            display.modelName?.let { modelName -> LlmCompactMeta(tr("Modell", "Model"), modelName) }
            display.lines.forEach { Text(it) }
            HorizontalDivider()
            Text(
                tr(
                    "Die Aktivierung von Fähigkeiten pro Konversation erfolgt in LocalChat.",
                    "Capability activation per conversation happens in LocalChat.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun lanDiagnostic(failure: Throwable): String {
    val causes = generateSequence(failure) { it.cause }.take(8).toList()
    return when {
        causes.any { it is javax.net.ssl.SSLPeerUnverifiedException } -> "TLS peer identity verification failed"
        causes.any { it is java.security.cert.CertificateExpiredException } -> "TLS certificate expired"
        causes.any { it is java.security.cert.CertificateNotYetValidException } -> "TLS certificate not yet valid"
        causes.any { it is java.security.cert.CertificateException } -> "TLS certificate rejected (check fingerprint and trust)"
        causes.any { it is javax.net.ssl.SSLException } -> "TLS handshake failed"
        causes.any { it is java.net.SocketTimeoutException } -> "Network timeout"
        causes.any { it is java.net.ConnectException } -> "Connection refused or unreachable"
        causes.any { it is java.net.UnknownHostException } -> "Host lookup failed"
        causes.any { it is java.security.GeneralSecurityException } -> "Stored credential could not be decrypted"
        failure is ProviderException -> {
            val httpStatus = Regex("HTTP ([0-9]{3})\\b").find(failure.message.orEmpty())?.groupValues?.get(1)
            if (httpStatus != null) "HTTP $httpStatus" else failure.errorCode
        }
        else -> failure.javaClass.simpleName
    }
}

internal fun configurationDiagnostic(failure: Throwable): String {
    val allowed = setOf(
        "HTTPS endpoint and model required.",
        TOKEN_REQUIRED_FOR_ENDPOINT,
        CERTIFICATE_CONFIRMATION_REQUIRED,
        "Token required.",
        "Valid bearer token required.",
        "Configuration could not be saved."
    )
    return when {
        failure.message in allowed -> failure.message.orEmpty()
        failure is IllegalArgumentException -> "Invalid configuration input (check certificate fingerprint)"
        failure is java.security.GeneralSecurityException -> "Android Keystore encryption failed"
        else -> failure.javaClass.simpleName
    }
}

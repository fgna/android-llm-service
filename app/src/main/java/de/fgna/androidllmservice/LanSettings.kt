package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmCompactMeta
import de.fgna.androidllmservice.ui.LlmHairlineSurface
import de.fgna.androidllmservice.ui.LlmSectionLabel
import kotlinx.coroutines.launch

@Composable
internal fun LanSettings(provider: LanInferenceProvider, state: LanProviderState, tr: (String, String) -> String) {
    var url by state.url
    var model by state.model
    var fingerprint by state.fingerprint
    var token by state.token
    var tokenSaved by remember(provider.id) { mutableStateOf(provider.hasSavedToken()) }
    var ready by remember(provider.id) { mutableStateOf(provider.profile().ready) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column {
        Text(if (ready) tr("Netzwerkprofil konfiguriert", "Network profile configured") else tr("Nicht konfiguriert", "Not configured"))
        OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS URL") }, singleLine = true)
        OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text(tr("Modell-ID", "Model ID")) }, singleLine = true)
        OutlinedTextField(token, { token = it }, modifier = Modifier.fillMaxWidth(), label = { Text(if (tokenSaved && token.isEmpty()) "Bearer token · ********" else "Bearer token") }, supportingText = { if (tokenSaved) Text(tr("Gespeichert. Nur zum Ändern eingeben; bei neuer URL oder neuem Zertifikat erneut eingeben.", "Saved. Leave blank to keep; re-enter for a new URL or certificate.")) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(fingerprint, { fingerprint = it }, modifier = Modifier.fillMaxWidth(), label = { Text("SHA-256 certificate fingerprint") }, supportingText = { Text(tr("Optional für private Zertifikate; aus vertrauenswürdiger Quelle übernehmen.", "Optional for private certificates; copy from a trusted source.")) })
        Button(enabled = !busy && url.isNotBlank() && model.isNotBlank() && (token.isNotBlank() || tokenSaved), onClick = {
            val result = runCatching { provider.configure(url, model, token, fingerprint) }
            status = if (result.isSuccess) tr("Gespeichert", "Saved") else tr("Konfiguration fehlgeschlagen", "Configuration failed")
            if (result.isSuccess) {
                token = ""
                tokenSaved = provider.hasSavedToken()
                state.discovery.value = initialCapabilityDiscovery(provider.profile().ready)
            }
            ready = provider.profile().ready
        }) { Text(tr("Speichern", "Save")) }
        Button(enabled = ready && !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    val result = provider.generate("Reply with OK.")
                    status = tr("Test erfolgreich", "Test passed") + " (" + result.generationMillis + " ms)"
                    state.discovery.value = capabilityDiscoveredByConnectionTest(result.modelName)
                } catch (failure: kotlinx.coroutines.CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    status = tr("Verbindungstest fehlgeschlagen", "Connection test failed") + ": " + lanDiagnostic(failure)
                    state.discovery.value = CapabilityDiscovery.Failed(lanDiagnostic(failure))
                } finally {
                    busy = false
                }
            }
        }) { Text(tr("Verbindung testen", "Test connection")) }
        if (status.isNotBlank()) Text(status)
    }
}

@Composable
internal fun AgentCapabilities(state: LanProviderState, tr: (String, String) -> String) {
    val discovery = state.discovery.value
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LlmSectionLabel(tr("Erkannte Fähigkeiten", "Discovered capabilities"))
            when (discovery) {
                CapabilityDiscovery.NotConfigured -> Text(
                    tr(
                        "Nicht konfiguriert. Fähigkeiten werden durch den Verbindungstest erkannt.",
                        "Not configured. Capabilities are discovered by the connection test.",
                    ),
                )
                CapabilityDiscovery.Untested -> Text(
                    tr(
                        "Noch nicht erkannt. Teste die Verbindung, um Fähigkeiten zu erkennen.",
                        "Not discovered yet. Test the connection to discover capabilities.",
                    ),
                )
                is CapabilityDiscovery.Discovered -> {
                    LlmCompactMeta(tr("Modell", "Model"), discovery.modelName.ifBlank { tr("(automatisch)", "(auto)") })
                    Text(tr("Fähigkeiten", "Capabilities") + ": " + discovery.capabilities.joinToString(", "))
                }
                is CapabilityDiscovery.Failed -> Text(
                    tr("Fähigkeitserkennung fehlgeschlagen", "Capability discovery failed") + ": " + discovery.reason,
                )
            }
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

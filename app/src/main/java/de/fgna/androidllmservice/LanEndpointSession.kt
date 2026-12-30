package de.fgna.androidllmservice

import androidx.compose.runtime.mutableStateOf

internal class LanEndpointSession(
    private val provider: LanEndpointProvider,
    val state: LanProviderState,
    private val tr: (String, String) -> String,
) {
    val tokenSaved = mutableStateOf(provider.hasSavedToken())
    val ready = mutableStateOf(provider.profile().ready)
    val status = mutableStateOf("")
    val busy = mutableStateOf(false)
    /** Whether [status] reports a problem. */
    val failed = mutableStateOf(false)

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
        failed.value = result.isFailure
        status.value = result.fold({ tr("Gespeichert", "Saved") }) { tr("Nicht gespeichert", "Not saved") + ": " + diagnosticText(configurationDiagnostic(it), tr) }
    }

    suspend fun runConnectionTest() {
        busy.value = true
        failed.value = false
        status.value = tr("Verbindung wird getestet …", "Testing the connection …")
        try {
            val result = provider.generate("Reply with OK.")
            status.value = tr("Verbindung funktioniert", "Connection works")
            state.discovery.value = capabilityDiscoveredByConnectionTest(result.modelName)
            if (provider.images) try {
                provider.checkImages()
                status.value += " · " + tr("Bilder gehen", "Pictures work")
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                failed.value = true
                status.value += "\n" + tr("Bilder gehen nicht", "Pictures do not work") + ": " + diagnosticText(lanDiagnostic(failure), tr)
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
            failed.value = true
            status.value = tr("Keine Verbindung", "No connection") + ": " + diagnosticText(lanDiagnostic(failure), tr)
            state.discovery.value = CapabilityDiscovery.Failed(lanDiagnostic(failure))
        } finally {
            busy.value = false
        }
    }
}

/** What the last test found, or null if there is nothing to say that the status does not say already. */
internal fun capabilityText(discovery: CapabilityDiscovery, tr: Tr): String? = when (discovery) {
    is CapabilityDiscovery.Discovered -> tr("Fähigkeiten", "Capabilities") + ": " + discovery.capabilities.joinToString()
    is CapabilityDiscovery.Failed -> tr("Fähigkeiten unbekannt", "Capabilities unknown") + ": " + diagnosticText(discovery.reason, tr)
    CapabilityDiscovery.NotConfigured, CapabilityDiscovery.Untested -> null
}

/** Diagnostics are English and safe to show; the common ones have a German text. */
internal fun diagnosticText(diagnostic: String, tr: Tr): String {
    val text = agentDiagnosticText(diagnostic)
    return tr(GERMAN[text] ?: text, text)
}

private val GERMAN = mapOf(
    "TLS peer identity verification failed" to "Zertifikat passt nicht zur Adresse",
    "TLS certificate expired" to "Zertifikat ist abgelaufen",
    "TLS certificate not yet valid" to "Zertifikat ist noch nicht gültig",
    "TLS certificate rejected (check fingerprint and trust)" to "Zertifikat abgelehnt, prüfe den Fingerabdruck",
    "TLS handshake failed" to "Sichere Verbindung nicht möglich",
    "Network timeout" to "Zeitüberschreitung",
    "Connection refused or unreachable" to "Server nicht erreichbar",
    "Host lookup failed" to "Adresse nicht gefunden",
    "Stored credential could not be decrypted" to "Token nicht lesbar, gib ihn neu ein",
    "HTTP 401" to "Token abgelehnt (HTTP 401)",
    "HTTP 403" to "Zugriff verweigert (HTTP 403)",
    "HTTPS endpoint and model required." to "Adresse mit https:// und Modell nötig",
    TOKEN_REQUIRED_FOR_ENDPOINT to "Gib den Token für die neue Adresse erneut ein",
    CERTIFICATE_CONFIRMATION_REQUIRED to "Bestätige den neuen Fingerabdruck",
    "Token required." to "Token fehlt",
    "Valid bearer token required." to "Token ungültig, er braucht mindestens 32 Zeichen",
    "Configuration could not be saved." to "Speichern nicht möglich",
    "Invalid configuration input (check certificate fingerprint)" to "Eingabe ungültig, prüfe den Fingerabdruck",
    "Android Keystore encryption failed" to "Token konnte nicht verschlüsselt werden",
)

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
        failure is ProviderException && failure.errorCode in AGENT_DIAGNOSTICS -> failure.errorCode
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

internal val AGENT_DIAGNOSTICS = setOf("ENGINE_UNAVAILABLE", "VERSION_UNSUPPORTED", "AUTH_REQUIRED", "ENTITLEMENT_REQUIRED", "QUOTA_EXCEEDED", "RUNTIME_FAILURE", "ISOLATION_REQUIRED", "OUTPUT_LIMIT", "TIMEOUT", "BUSY", "SYNTHETIC_ONLY", "TRANSPORT_AUTH_REQUIRED", "ENGINE_MISMATCH")

internal fun agentDiagnostic(failure: Throwable): String = agentDiagnosticText(lanDiagnostic(failure))

private fun agentDiagnosticText(code: String): String = when (code) {
    "ENGINE_UNAVAILABLE" -> "Selected engine or model is unavailable. Install the CLI and adapter, or check the exact model ID."
    "VERSION_UNSUPPORTED" -> "CLI or adapter version is unsupported. Use the version in the setup script."
    "AUTH_REQUIRED" -> "Provider login is required on the host. Credentials must stay on the host."
    "ENTITLEMENT_REQUIRED" -> "Provider entitlement or billing is required. A subscription may not include API access."
    "QUOTA_EXCEEDED" -> "Provider quota or rate limit exceeded. Check the provider account and retry."
    "ISOLATION_REQUIRED" -> "Host isolation is not verified. Complete the host setup checkpoint before running a prompt."
    "TRANSPORT_AUTH_REQUIRED" -> "HTTPS token was rejected. Check the service token separately from provider login."
    "TIMEOUT" -> "Agent timed out. Retry after checking host runtime health."
    "BUSY" -> "Host is busy. Wait and retry."
    "RUNTIME_FAILURE", "OUTPUT_LIMIT", "ENGINE_MISMATCH" -> "Agent runtime failed or returned an invalid response. Check the selected CLI/version on the host."
    else -> code
}

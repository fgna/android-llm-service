package de.fgna.androidllmservice

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

internal sealed class CapabilityDiscovery {
    data object NotConfigured : CapabilityDiscovery()
    data object Untested : CapabilityDiscovery()
    data class Discovered(val capabilities: List<String>, val modelName: String) : CapabilityDiscovery()
    data class Failed(val reason: String) : CapabilityDiscovery()
}

internal fun initialCapabilityDiscovery(ready: Boolean): CapabilityDiscovery =
    if (ready) CapabilityDiscovery.Untested else CapabilityDiscovery.NotConfigured

internal fun capabilityDiscoveredByConnectionTest(modelName: String, extra: List<String> = emptyList()): CapabilityDiscovery =
    CapabilityDiscovery.Discovered(listOf("text") + extra, modelName)

/** Fingerprints are lowercase hex; empty means the system trust store decides. */
internal data class CertificateChange(val previous: String, val next: String)

private fun normalizeEndpoint(value: String) = value.trim().trimEnd('/')

private fun comparableFingerprint(value: String): String =
    runCatching { normalizeCertificateFingerprint(value) }.getOrDefault(value.trim())

internal class LanProviderState(
    val url: MutableState<String>,
    val model: MutableState<String>,
    val fingerprint: MutableState<String>,
    val token: MutableState<String>,
    val discovery: MutableState<CapabilityDiscovery>,
    val temperature: MutableState<String> = mutableStateOf(""),
    val thinking: MutableState<Boolean> = mutableStateOf(true),
    val images: MutableState<Boolean> = mutableStateOf(false),
) {
    /** True while the form differs from what a connection test or a client request would use. */
    fun differsFromSaved(provider: LanEndpointProvider): Boolean =
        normalizeEndpoint(url.value) != normalizeEndpoint(provider.savedBaseUrl()) ||
            model.value.trim() != provider.profile().modelName ||
            comparableFingerprint(fingerprint.value) != comparableFingerprint(provider.savedFingerprint()) ||
            token.value.isNotEmpty() || !temperatureValid || parseTemperature(temperature.value) != provider.temperature ||
            thinking.value != provider.thinking || images.value != provider.images

    val temperatureValid: Boolean get() = temperature.value.isBlank() || parseTemperature(temperature.value) != null

    /** The saved credential would move to a different certificate and needs the owner's consent. */
    fun certificateChange(provider: LanEndpointProvider): CertificateChange? {
        val previous = comparableFingerprint(provider.savedFingerprint())
        val next = comparableFingerprint(fingerprint.value)
        return if (provider.hasSavedToken() && token.value.isBlank() && previous != next &&
            normalizeEndpoint(url.value) == normalizeEndpoint(provider.savedBaseUrl())) CertificateChange(previous, next) else null
    }

    companion object {
        fun forProvider(provider: LanEndpointProvider): LanProviderState {
            val profile = provider.profile()
            return forSavedValues(
                baseUrl = provider.savedBaseUrl(),
                modelName = profile.modelName,
                fingerprint = provider.savedFingerprint(),
                ready = profile.ready,
            ).apply {
                temperature.value = provider.temperature?.toString().orEmpty()
                thinking.value = provider.thinking
                images.value = provider.images
            }
        }

        fun forSavedValues(baseUrl: String, modelName: String, fingerprint: String, ready: Boolean) = LanProviderState(
            url = mutableStateOf(baseUrl),
            model = mutableStateOf(modelName),
            fingerprint = mutableStateOf(fingerprint),
            token = mutableStateOf(""),
            discovery = mutableStateOf(initialCapabilityDiscovery(ready)),
        )
    }
}
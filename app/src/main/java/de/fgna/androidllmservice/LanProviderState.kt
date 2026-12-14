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

internal fun capabilityDiscoveredByConnectionTest(modelName: String): CapabilityDiscovery =
    CapabilityDiscovery.Discovered(listOf("text"), modelName)

internal class LanProviderState(
    val url: MutableState<String>,
    val model: MutableState<String>,
    val fingerprint: MutableState<String>,
    val token: MutableState<String>,
    val discovery: MutableState<CapabilityDiscovery>,
) {
    companion object {
        fun forProvider(provider: LanInferenceProvider): LanProviderState {
            val profile = provider.profile()
            return forSavedValues(
                baseUrl = provider.savedBaseUrl(),
                modelName = profile.modelName,
                fingerprint = provider.savedFingerprint(),
                ready = profile.ready,
            )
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
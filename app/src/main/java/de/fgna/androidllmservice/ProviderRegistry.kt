package de.fgna.androidllmservice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal class ProviderRegistry(context: Context, private val modelStore: ModelStore) {
    private val onDevice = OnDeviceInferenceProvider(context, modelStore)
    private val servers = NetworkServers(context)

    fun modelsJson(): String {
        val active = modelStore.current()?.id
        return JSONArray(modelStore.all().map { model ->
            JSONObject().put("id", model.id).put("name", model.displayName)
                .put("sizeBytes", model.sizeBytes).put("active", model.id == active)
        }).toString()
    }

    fun provider(id: String): InferenceProvider = when (id) {
        onDevice.id -> onDevice
        else -> servers.agentProvider(id) ?: servers.offeredProvider(id) ?: throw IllegalArgumentException("Unknown provider profile '$id'.")
    }

    fun isAgent(id: String): Boolean = servers.agents().any { it.id == id }

    suspend fun agentCapabilitiesJson(id: String): String = servers.agentEndpoint(id).discoverCapabilities()

    fun configureLan(baseUrl: String, model: String) {
        servers.endpoint(ProviderIds.LAN).configure(baseUrl, model)
    }

    fun profilesJson(includeNetwork: Boolean = true): String {
        val array = JSONArray()
        val network = if (includeNetwork) servers.servers().filter { it.offered }.map { servers.endpoint(it.id) } + servers.agents().filter { it.enabled }.map { servers.agentEndpoint(it.id) } else emptyList()
        (listOf(onDevice) + network).map { it.profile() }.forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("label", profile.label)
                    .put("modelName", profile.modelName)
                    .put("ready", profile.ready)
                    .put("supportsText", profile.supportsText)
                    .put("supportsImage", profile.supportsImage)
                    .put("type", if (profile.agent) "agent" else "model")
                    .put("server", profile.server)
                    .apply { if (profile.engine != null) put("engine", profile.engine) }
                    .apply { if (profile.thinking != null) put("thinking", profile.thinking) },
            )
        }
        return array.toString()
    }
}

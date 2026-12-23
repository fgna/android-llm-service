package de.fgna.androidllmservice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal class ProviderRegistry(context: Context, private val modelStore: ModelStore) {
    private val onDevice = OnDeviceInferenceProvider(context, modelStore)
    private val lan = LanInferenceProvider(context)
    private val agent = LanInferenceProvider(context, agent = true)

    fun modelsJson(): String {
        val active = modelStore.current()?.id
        return JSONArray(modelStore.all().map { model ->
            JSONObject().put("id", model.id).put("name", model.displayName)
                .put("sizeBytes", model.sizeBytes).put("active", model.id == active)
        }).toString()
    }

    fun provider(id: String): InferenceProvider = when (id) {
        onDevice.id -> onDevice
        lan.id -> lan
        agent.id -> agent
        else -> throw IllegalArgumentException("Unknown provider profile '$id'.")
    }

    suspend fun agentCapabilitiesJson(): String = agent.discoverCapabilities()

    fun configureLan(baseUrl: String, model: String) {
        lan.configure(baseUrl, model)
    }

    fun profilesJson(includeNetwork: Boolean = true): String {
        val array = JSONArray()
        (if (includeNetwork) listOf(onDevice.profile(), lan.profile(), agent.profile()) else listOf(onDevice.profile())).forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("label", profile.label)
                    .put("modelName", profile.modelName)
                    .put("ready", profile.ready)
                    .put("supportsText", profile.supportsText)
                    .put("supportsImage", profile.supportsImage),
            )
        }
        return array.toString()
    }
}

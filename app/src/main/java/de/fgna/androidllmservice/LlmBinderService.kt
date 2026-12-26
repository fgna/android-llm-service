package de.fgna.androidllmservice

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.util.UUID

internal fun copyBounded(input: java.io.InputStream, output: java.io.OutputStream, limit: Long) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return
        total += count
        if (total > limit) throw ProviderException("INVALID_REQUEST", "Image exceeds the size limit.")
        output.write(buffer, 0, count)
    }
}

/** What a client may choose for one request; null keeps the owner's setting. */
internal data class RequestOptions(val thinking: Boolean? = null)

/** Unknown options are ignored, so that newer clients keep working. */
internal fun requestOptions(json: String?): RequestOptions =
    if (json == null) RequestOptions()
    else org.json.JSONObject(json).let { RequestOptions(if (it.has("thinking")) it.get("thinking") as Boolean else null) }

class LlmBinderService : Service() {
    private val modelStore by lazy { ModelStore(this) }
    private val providers by lazy { ProviderRegistry(this, modelStore) }
    private val networkGrant by lazy { NetworkClientGrant(this) }
    private val requests by lazy { BinderRequests(providers::provider, ::canUseNetworkProvider) }

    private val binder = object : ILlmService.Stub() {
        override fun isModelReady(): Boolean = modelStore.current() != null
        override fun getActiveModelName(): String = modelStore.current()?.displayName.orEmpty()
        override fun getProviderProfilesJson(): String = providers.profilesJson(canUseNetworkProvider(Binder.getCallingUid()))

        override fun configureLanProvider(baseUrl: String?, model: String?) {
            if (Binder.getCallingUid() != applicationInfo.uid) {
                throw SecurityException("Network configuration is restricted to the service owner.")
            }
            providers.configureLan(baseUrl.orEmpty(), model.orEmpty())
        }

        override fun generate(prompt: String?, callback: ILlmCallback?) {
            generateWithProfile("on-device", prompt, callback)
        }

        override fun generateWithProfile(
            profileId: String?,
            prompt: String?,
            callback: ILlmCallback?,
        ) {
            generateWithRequest(UUID.randomUUID().toString(), profileId, prompt, callback)
        }

        override fun generateWithRequest(requestId: String?, profileId: String?, prompt: String?, callback: ILlmCallback?) {
            if (callback == null) return
            requests.start(BinderRequests.Request(Binder.getCallingUid(), requestId, profileId, prompt, callbacks(callback)) { generate(it) })
        }

        override fun generateWithRequestMetadata(requestId: String?, profileId: String?, prompt: String?, callback: ILlmResultCallback?) {
            if (callback == null) return
            requests.start(BinderRequests.Request(Binder.getCallingUid(), requestId, profileId, prompt, callbacks(callback)) { generate(it) })
        }

        override fun getAgentCapabilitiesJson(): String = getAgentCapabilitiesForProfile(NetworkServers.AGENT)

        override fun getAgentCapabilitiesForProfile(profileId: String?): String {
            if (!canUseNetworkProvider(Binder.getCallingUid())) throw SecurityException("Network access denied")
            return try {
                kotlinx.coroutines.runBlocking { providers.agentCapabilitiesJson(profileId.orEmpty()) }
            } catch (failure: Exception) {
                throw CapabilityDiscoveryFailure.translate(failure)
            }
        }

        override fun generateWithCapabilities(requestId: String?, profileId: String?, prompt: String?,
            capabilitiesJson: String?, callback: ILlmResultCallback?) {
            generateWithPublicQuery(requestId, profileId, prompt, capabilitiesJson, null, callback)
        }

        override fun generateWithPublicQuery(requestId: String?, profileId: String?, prompt: String?,
            capabilitiesJson: String?, publicQuery: String?, callback: ILlmResultCallback?) {
            if (callback == null) return
            startAgent(requestId, profileId, prompt, capabilitiesJson, publicQuery, callbacks(callback))
        }

        override fun getApiVersion(): Int = API_VERSION

        override fun getModelsJson(): String = providers.modelsJson()

        override fun generateStreaming(requestId: String?, profileId: String?, modelId: String?,
            prompt: String?, callback: ILlmStreamCallback?) =
            generateStreamingWithOptions(requestId, profileId, modelId, prompt, null, callback)

        override fun generateStreamingWithOptions(requestId: String?, profileId: String?, modelId: String?,
            prompt: String?, optionsJson: String?, callback: ILlmStreamCallback?) {
            if (callback == null) return
            startModel(requestId, profileId, modelId, prompt, null, optionsJson, callback)
        }

        override fun generateStreamingWithImage(requestId: String?, profileId: String?, modelId: String?, prompt: String?,
            image: ParcelFileDescriptor?, optionsJson: String?, callback: ILlmStreamCallback?) {
            if (callback == null || image == null) {
                image?.close()
                callback?.let { callbacks(it).onError("INVALID_REQUEST", "An image is required.") }
                return
            }
            startModel(requestId, profileId, modelId, prompt, image, optionsJson, callback)
        }

        override fun generateAgentStreaming(requestId: String?, profileId: String?, prompt: String?,
            capabilitiesJson: String?, publicQuery: String?, callback: ILlmStreamCallback?) {
            if (callback == null) return
            startAgent(requestId, profileId, prompt, capabilitiesJson, publicQuery, callbacks(callback), tokens(callback))
        }

        override fun cancelRequest(requestId: String?): Boolean =
            requests.cancel(Binder.getCallingUid(), requestId?.trim().orEmpty())

        override fun generateWithImage(prompt: String?, image: ParcelFileDescriptor?, callback: ILlmCallback?) {
            if (callback == null || image == null) {
                image?.close()
                callback?.let { callbacks(it).onError("INVALID_REQUEST", "Prompt and image are required.") }
                return
            }
            requests.start(BinderRequests.Request(Binder.getCallingUid(), UUID.randomUUID().toString(), ProviderIds.ON_DEVICE,
                prompt, callbacks(callback), release = { runCatching { image.close() } }) { withImageFile(image) { path -> generateWithImage(it, path) } })
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        requests.close()
        super.onDestroy()
    }

    /** Takes over [image] and closes it once the request has ended or was refused. */
    private fun startModel(requestId: String?, profileId: String?, modelId: String?, prompt: String?,
        image: ParcelFileDescriptor?, optionsJson: String?, callback: ILlmStreamCallback) {
        val callbacks = callbacks(callback)
        fun refuse(message: String) {
            image?.close()
            callbacks.onError("INVALID_REQUEST", message)
        }
        val options = runCatching { requestOptions(optionsJson) }.getOrElse { return refuse("Invalid request options") }
        if (!modelId.isNullOrBlank() && profileId != ProviderIds.ON_DEVICE) {
            return refuse("A model can only be selected for the on-device profile.")
        }
        val onToken = tokens(callback)
        requests.start(BinderRequests.Request(Binder.getCallingUid(), requestId, profileId, prompt, callbacks,
            release = { runCatching { image?.close() } }) {
            when (this) {
                is OnDeviceInferenceProvider -> if (image == null) generateStreaming(modelId, it, onToken = onToken)
                    else withImageFile(image) { path -> generateStreaming(modelId, it, path, onToken) }
                is LanInferenceProvider -> if (image == null) generateStreaming(it, options.thinking, onToken)
                    else withImageFile(image) { path -> generateStreamingWithImage(it, path, options.thinking, onToken) }
                else -> if (image == null) generateStreaming(it, onToken) else throw noImages()
            }
        })
    }

    private suspend fun withImageFile(image: ParcelFileDescriptor, generate: suspend (String) -> GenerationResult): GenerationResult {
        val copy = File.createTempFile("binder-image-", ".jpg", cacheDir)
        try {
            FileInputStream(image.fileDescriptor).use { input ->
                copy.outputStream().use { output -> copyBounded(input, output, MAX_IMAGE_BYTES) }
            }
            if (copy.length() == 0L) throw ProviderException("INVALID_REQUEST", "Image payload is empty.")
            return generate(copy.absolutePath)
        } finally {
            copy.delete()
        }
    }

    private fun callbacks(callback: ILlmCallback) = RequestCallbacks(
        onSuccess = { callback.onSuccess(it.text, it.initializationMillis, it.generationMillis, it.coldStart) },
        onError = callback::onError,
        binder = callback.asBinder(),
    )

    private fun callbacks(callback: ILlmResultCallback) = RequestCallbacks(
        onSuccess = { callback.onSuccess(it.text, it.initializationMillis, it.generationMillis, it.coldStart, it.providerId, it.modelName) },
        onError = callback::onError,
        binder = callback.asBinder(),
    )

    private fun callbacks(callback: ILlmStreamCallback) = RequestCallbacks(
        onSuccess = { callback.onSuccess(it.text, it.initializationMillis, it.generationMillis, it.coldStart, it.providerId, it.modelName) },
        onError = callback::onError,
        binder = callback.asBinder(),
    )

    private fun tokens(callback: ILlmStreamCallback): (String) -> Unit = { delta -> toClient { callback.onToken(delta) } }

    private fun startAgent(requestId: String?, profileId: String?, prompt: String?, capabilitiesJson: String?,
        publicQuery: String?, callbacks: RequestCallbacks, onToken: ((String) -> Unit)? = null) {
        val selected = agentSelection(profileId, capabilitiesJson, publicQuery, callbacks.onError) ?: return
        requests.start(BinderRequests.Request(Binder.getCallingUid(), requestId, profileId, prompt, callbacks) {
            (this as LanInferenceProvider).generateWithCapabilities(it, selected, publicQuery, onToken)
        })
    }

    /** The requested capabilities, or null after reporting why they are not acceptable. */
    private fun agentSelection(profileId: String?, capabilitiesJson: String?, publicQuery: String?,
        onError: (String, String) -> Unit): org.json.JSONArray? {
        val selected = runCatching { org.json.JSONArray(capabilitiesJson ?: "[]") }.getOrNull()
        if (!providers.isAgent(profileId.orEmpty()) || selected == null || selected.length() > 32 ||
            (0 until selected.length()).any { selected.opt(it) !is String }) {
            onError("INVALID_REQUEST", "Invalid capability selection")
            return null
        }
        val web = (0 until selected.length()).any { selected.optString(it) == "web" }
        if ((web && (publicQuery == null || publicQuery.trim().length !in 1..500)) || (!web && publicQuery != null)) {
            onError("INVALID_REQUEST", "Explicit public query required for web")
            return null
        }
        return selected
    }

    private fun canUseNetworkProvider(uid: Int): Boolean = networkGrant.allows(uid)

    private companion object {
        const val API_VERSION = 6
        const val MAX_IMAGE_BYTES = 32L * 1024 * 1024
    }
}

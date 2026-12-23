package de.fgna.androidllmservice

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private data class RequestKey(val callerUid: Int, val requestId: String)
private data class RequestCallbacks(
    val onSuccess: (GenerationResult) -> Unit,
    val onError: (String, String) -> Unit,
    val binder: IBinder? = null,
)
private data class ActiveRequest(val job: Job, val callbacks: RequestCallbacks)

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

class LlmBinderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val modelStore by lazy { ModelStore(this) }
    private val providers by lazy { ProviderRegistry(this, modelStore) }
    private val networkGrant by lazy { NetworkClientGrant(this) }
    private val requests = ConcurrentHashMap<RequestKey, ActiveRequest>()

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

        override fun generateWithRequest(
            requestId: String?,
            profileId: String?,
            prompt: String?,
            callback: ILlmCallback?,
        ) {
            if (callback == null) return
            startRequest(
                callerUid = Binder.getCallingUid(),
                requestId = requestId,
                profileId = profileId,
                prompt = prompt,
                callbacks = RequestCallbacks(
                    onSuccess = { result -> safeSuccess(callback, result) },
                    onError = { code, message -> safeError(callback, code, message) },
                    binder = callback.asBinder(),
                ),
            )
        }

        override fun generateWithRequestMetadata(
            requestId: String?,
            profileId: String?,
            prompt: String?,
            callback: ILlmResultCallback?,
        ) {
            if (callback == null) return
            startRequest(
                callerUid = Binder.getCallingUid(),
                requestId = requestId,
                profileId = profileId,
                prompt = prompt,
                callbacks = RequestCallbacks(
                    onSuccess = { result -> safeMetadataSuccess(callback, result) },
                    onError = { code, message -> safeError(callback, code, message) },
                    binder = callback.asBinder(),
                ),
            )
        }

        override fun getAgentCapabilitiesJson(): String {
            if (!canUseNetworkProvider(Binder.getCallingUid())) throw SecurityException("Network access denied")
            return try {
                kotlinx.coroutines.runBlocking { providers.agentCapabilitiesJson() }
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
            val selected = agentSelection(profileId, capabilitiesJson, publicQuery) { code, message ->
                safeError(callback, code, message)
            } ?: return
            startRequest(Binder.getCallingUid(), requestId, profileId, prompt,
                RequestCallbacks({ result -> safeMetadataSuccess(callback, result) },
                    { code, message -> safeError(callback, code, message) }, callback.asBinder()), selected, publicQuery)
        }

        override fun getApiVersion(): Int = API_VERSION

        override fun getModelsJson(): String = providers.modelsJson()

        override fun generateStreaming(requestId: String?, profileId: String?, modelId: String?,
            prompt: String?, callback: ILlmStreamCallback?) {
            if (callback == null) return
            val callbacks = streamCallbacks(callback)
            if (!modelId.isNullOrBlank() && profileId != ProviderIds.ON_DEVICE) {
                callbacks.onError("INVALID_REQUEST", "A model can only be selected for the on-device profile.")
                return
            }
            startRequest(Binder.getCallingUid(), requestId, profileId, prompt, callbacks,
                modelId = modelId, onToken = { delta -> ignoreDeadClient { callback.onToken(delta) } })
        }

        override fun generateAgentStreaming(requestId: String?, profileId: String?, prompt: String?,
            capabilitiesJson: String?, publicQuery: String?, callback: ILlmStreamCallback?) {
            if (callback == null) return
            val callbacks = streamCallbacks(callback)
            val selected = agentSelection(profileId, capabilitiesJson, publicQuery, callbacks.onError) ?: return
            startRequest(Binder.getCallingUid(), requestId, profileId, prompt, callbacks, selected, publicQuery,
                onToken = { delta -> ignoreDeadClient { callback.onToken(delta) } })
        }

        override fun cancelRequest(requestId: String?): Boolean {
            val cleanRequestId = requestId?.trim().orEmpty()
            if (cleanRequestId.isBlank()) return false
            val requestKey = RequestKey(Binder.getCallingUid(), cleanRequestId)
            val active = requests.remove(requestKey) ?: return false
            active.job.cancel(CancellationException("Cancelled by Binder client."))
            active.callbacks.onError(
                ProviderErrorCodes.REQUEST_CANCELLED,
                "Request '$cleanRequestId' was cancelled.",
            )
            return true
        }

        override fun generateWithImage(
            prompt: String?,
            image: ParcelFileDescriptor?,
            callback: ILlmCallback?,
        ) {
            if (callback == null) {
                image?.close()
                return
            }
            val cleanPrompt = prompt?.trim().orEmpty()
            if (cleanPrompt.isBlank() || image == null) {
                image?.close()
                safeError(callback, "INVALID_REQUEST", "Prompt and image are required.")
                return
            }
            val provider = providers.provider("on-device")
            if (!provider.profile().ready) {
                image.close()
                safeError(callback, ProviderErrorCodes.PROVIDER_NOT_READY, "On-device provider is not ready.")
                return
            }

            scope.launch(Dispatchers.IO) {
                val tempImage = File.createTempFile("binder-image-", ".jpg", cacheDir)
                try {
                    FileInputStream(image.fileDescriptor).use { input ->
                        tempImage.outputStream().use { output -> copyBounded(input, output, MAX_IMAGE_BYTES) }
                    }
                    check(tempImage.length() > 0L) { "Image payload is empty." }
                    val result = provider.generateWithImage(cleanPrompt, tempImage.absolutePath)
                    safeSuccess(callback, result)
                } catch (failure: Throwable) {
                    val error = failure.toProviderError()
                    safeError(callback, error.code, error.message)
                } finally {
                    runCatching { image.close() }
                    tempImage.delete()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        requests.forEach { (requestKey, active) ->
            if (requests.remove(requestKey, active)) {
                active.job.cancel(CancellationException("Service destroyed."))
                active.callbacks.onError(
                    ProviderErrorCodes.REQUEST_CANCELLED,
                    "Request '${requestKey.requestId}' was cancelled because the service stopped.",
                )
            }
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun streamCallbacks(callback: ILlmStreamCallback) = RequestCallbacks(
        onSuccess = { result -> ignoreDeadClient { callback.onSuccess(result.text,
            result.initializationMillis, result.generationMillis, result.coldStart,
            result.providerId, result.modelName) } },
        onError = { code, message -> ignoreDeadClient { callback.onError(code, message) } },
        binder = callback.asBinder(),
    )

    /** The requested capabilities, or null after reporting why they are not acceptable. */
    private fun agentSelection(profileId: String?, capabilitiesJson: String?, publicQuery: String?,
        onError: (String, String) -> Unit): org.json.JSONArray? {
        val selected = runCatching { org.json.JSONArray(capabilitiesJson ?: "[]") }.getOrNull()
        if (profileId != "agent" || selected == null || selected.length() > 32 ||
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

    private fun startRequest(
        callerUid: Int,
        requestId: String?,
        profileId: String?,
        prompt: String?,
        callbacks: RequestCallbacks,
        capabilities: org.json.JSONArray? = null,
        publicQuery: String? = null,
        modelId: String? = null,
        onToken: ((String) -> Unit)? = null,
    ) {
        val cleanRequestId = requestId?.trim().orEmpty()
        val requestKey = RequestKey(callerUid, cleanRequestId)
        val cleanPrompt = prompt?.trim().orEmpty()
        if (cleanRequestId.isBlank() || cleanPrompt.isBlank()) {
            callbacks.onError("INVALID_REQUEST", "Request ID and prompt must not be blank.")
            return
        }

        val provider = runCatching { providers.provider(profileId.orEmpty()) }
            .getOrElse { failure ->
                callbacks.onError(
                    ProviderErrorCodes.UNKNOWN_PROVIDER,
                    failure.message ?: "Unknown provider profile.",
                )
                return
            }
        if (provider.id != ProviderIds.ON_DEVICE && !canUseNetworkProvider(callerUid)) {
            callbacks.onError("PROVIDER_ACCESS_DENIED", "Network provider access has not been granted.")
            return
        }
        if (!provider.profile().ready) {
            callbacks.onError(
                ProviderErrorCodes.PROVIDER_NOT_READY,
                "Provider '${provider.id}' is not configured or ready.",
            )
            return
        }

        lateinit var active: ActiveRequest
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (provider.id != ProviderIds.ON_DEVICE && !canUseNetworkProvider(callerUid)) {
                    throw ProviderException("PROVIDER_ACCESS_DENIED", "Network provider access has been revoked.")
                }
                val result = when {
                    capabilities != null && provider is LanInferenceProvider ->
                        provider.generateWithCapabilities(cleanPrompt, capabilities, publicQuery, onToken)
                    onToken != null && provider is OnDeviceInferenceProvider ->
                        provider.generateStreaming(modelId, cleanPrompt, onToken)
                    onToken != null -> provider.generateStreaming(cleanPrompt, onToken)
                    else -> provider.generate(cleanPrompt)
                }
                if (requests.remove(requestKey, active)) {
                    callbacks.onSuccess(result)
                }
            } catch (_: CancellationException) {
                // cancelRequest owns the single terminal cancellation callback.
            } catch (failure: Throwable) {
                if (requests.remove(requestKey, active)) {
                    val error = failure.toProviderError()
                    callbacks.onError(error.code, error.message)
                }
            } finally {
                requests.remove(requestKey, active)
            }
        }
        active = ActiveRequest(job, callbacks)
        if (requests.putIfAbsent(requestKey, active) != null) {
            job.cancel()
            callbacks.onError(
                ProviderErrorCodes.REQUEST_ALREADY_ACTIVE,
                "Request ID '$cleanRequestId' is already active.",
            )
            return
        }
        // A killed client can never read the result; stop computing for it.
        val binder = callbacks.binder
        if (binder != null) {
            val death = IBinder.DeathRecipient {
                if (requests.remove(requestKey, active)) job.cancel(CancellationException("Client died."))
            }
            try {
                binder.linkToDeath(death, 0)
                job.invokeOnCompletion { runCatching { binder.unlinkToDeath(death, 0) } }
            } catch (_: RemoteException) {
                requests.remove(requestKey, active)
                job.cancel()
                return
            }
        }
        job.start()
    }

    private inline fun ignoreDeadClient(call: () -> Unit) {
        try {
            call()
        } catch (_: RemoteException) {
            // The death recipient cancels the request.
        }
    }

    private fun canUseNetworkProvider(uid: Int): Boolean = networkGrant.allows(uid)

    private fun safeSuccess(callback: ILlmCallback, result: GenerationResult) {
        try {
            callback.onSuccess(
                result.text,
                result.initializationMillis,
                result.generationMillis,
                result.coldStart,
            )
        } catch (_: RemoteException) {
            // Client disconnected. Provider state remains valid for future clients.
        }
    }

    private fun safeMetadataSuccess(callback: ILlmResultCallback, result: GenerationResult) {
        try {
            callback.onSuccess(
                result.text,
                result.initializationMillis,
                result.generationMillis,
                result.coldStart,
                result.providerId,
                result.modelName,
            )
        } catch (_: RemoteException) {
            // Client disconnected. Provider state remains valid for future clients.
        }
    }

    private fun safeError(callback: ILlmCallback, code: String, message: String) {
        try {
            callback.onError(code, message)
        } catch (_: RemoteException) {
            // Client disconnected before receiving the error.
        }
    }

    private fun safeError(callback: ILlmResultCallback, code: String, message: String) {
        try {
            callback.onError(code, message)
        } catch (_: RemoteException) {
            // Client disconnected before receiving the error.
        }
    }

    private companion object {
        const val API_VERSION = 3
        const val MAX_IMAGE_BYTES = 32L * 1024 * 1024
    }
}

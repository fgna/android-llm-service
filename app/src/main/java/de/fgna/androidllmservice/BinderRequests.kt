package de.fgna.androidllmservice

import android.os.IBinder
import android.os.RemoteException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class RequestCallbacks(
    onSuccess: (GenerationResult) -> Unit,
    onError: (String, String) -> Unit,
    val binder: IBinder,
) {
    val onSuccess: (GenerationResult) -> Unit = { result -> toClient { onSuccess(result) } }
    val onError: (String, String) -> Unit = { code, message -> toClient { onError(code, message) } }
}

/** Binder rethrows a client's exceptions here; a faulty or dead client must not stop the service. */
internal inline fun toClient(call: () -> Unit) {
    try {
        call()
    } catch (_: RemoteException) {
        // The death recipient cancels the request.
    } catch (_: RuntimeException) {
        // Thrown by the client's callback.
    }
}

/**
 * All running Binder requests. Every request that [start] accepts or rejects ends with exactly one
 * callback, unless its client died, and always with [Request.release].
 */
internal class BinderRequests(
    private val provider: (String) -> InferenceProvider,
    private val networkAllowed: (Int) -> Boolean,
) {
    class Request(
        val callerUid: Int,
        id: String?,
        profileId: String?,
        prompt: String?,
        val callbacks: RequestCallbacks,
        val release: () -> Unit = {},
        val generate: suspend InferenceProvider.(prompt: String) -> GenerationResult,
    ) {
        val id = id?.trim().orEmpty()
        val profileId = profileId.orEmpty()
        val prompt = prompt?.trim().orEmpty()
    }

    private data class Key(val callerUid: Int, val requestId: String)
    private class Active(val job: Job, val callbacks: RequestCallbacks)

    // Not the main thread: image requests read from the client.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = ConcurrentHashMap<Key, Active>()
    /** Unfinished jobs per app, including cancelled ones that still hold resources. */
    private val unfinished = ConcurrentHashMap<Int, AtomicInteger>()

    fun start(request: Request) {
        val refusal = refusal(request)
        if (refusal != null) {
            request.release()
            request.callbacks.onError(refusal.code, refusal.message)
            return
        }
        val count = unfinished.getOrPut(request.callerUid) { AtomicInteger() }
        if (count.incrementAndGet() > MAX_PER_APP) {
            count.decrementAndGet()
            request.release()
            request.callbacks.onError(ProviderErrorCodes.TOO_MANY_REQUESTS, "At most $MAX_PER_APP requests per app can run or wait.")
            return
        }
        val provider = provider(request.profileId)
        val key = Key(request.callerUid, request.id)
        lateinit var current: Active
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val outcome = try {
                if (!mayUse(provider, request.callerUid)) {
                    throw ProviderException("PROVIDER_ACCESS_DENIED", "Network provider access has been revoked.")
                }
                Result.success(provider.(request.generate)(request.prompt))
            } catch (cancelled: CancellationException) {
                throw cancelled // Reported on completion.
            } catch (failure: Throwable) {
                Result.failure(failure)
            }
            // Whoever removes the entry owns the terminal callback.
            if (active.remove(key, current)) outcome.fold(request.callbacks.onSuccess) { failure ->
                failure.toProviderError().let { request.callbacks.onError(it.code, it.message) }
            }
        }
        current = Active(job, request.callbacks)
        if (active.putIfAbsent(key, current) != null) {
            job.cancel()
            count.decrementAndGet()
            request.release()
            request.callbacks.onError(ProviderErrorCodes.REQUEST_ALREADY_ACTIVE, "Request ID '${request.id}' is already active.")
            return
        }
        // A killed client can never read the result; stop computing for it.
        val death = IBinder.DeathRecipient {
            if (active.remove(key, current)) job.cancel(CancellationException("Client died."))
        }
        job.invokeOnCompletion {
            count.decrementAndGet()
            runCatching { request.callbacks.binder.unlinkToDeath(death, 0) }
            request.release()
            if (active.remove(key, current)) reportCancelled(request.callbacks, request.id)
        }
        try {
            request.callbacks.binder.linkToDeath(death, 0)
        } catch (_: RemoteException) {
            active.remove(key, current)
            job.cancel()
            return
        }
        job.start()
    }

    /** Null if the request may start. */
    private fun refusal(request: Request): ProviderError? {
        if (request.id.isBlank() || request.prompt.isBlank()) {
            return ProviderError("INVALID_REQUEST", "Request ID and prompt must not be blank.")
        }
        val provider = runCatching { provider(request.profileId) }.getOrElse { failure ->
            return ProviderError(ProviderErrorCodes.UNKNOWN_PROVIDER, failure.message ?: "Unknown provider profile.")
        }
        if (!mayUse(provider, request.callerUid)) {
            return ProviderError("PROVIDER_ACCESS_DENIED", "Network provider access has not been granted.")
        }
        if (!provider.profile().ready) {
            return ProviderError(ProviderErrorCodes.PROVIDER_NOT_READY, "Provider '${provider.id}' is not configured or ready.")
        }
        return null
    }

    private fun mayUse(provider: InferenceProvider, uid: Int) = provider.id == ProviderIds.ON_DEVICE || networkAllowed(uid)

    fun cancel(callerUid: Int, requestId: String): Boolean {
        val current = active.remove(Key(callerUid, requestId)) ?: return false
        current.job.cancel(CancellationException("Cancelled by Binder client."))
        reportCancelled(current.callbacks, requestId)
        return true
    }

    /** Ends every request. Later ones are answered as cancelled. */
    fun close() = scope.cancel(CancellationException("Service destroyed."))

    private fun reportCancelled(callbacks: RequestCallbacks, requestId: String) =
        callbacks.onError(ProviderErrorCodes.REQUEST_CANCELLED, "Request '$requestId' was cancelled.")

    companion object {
        const val MAX_PER_APP = 16
    }
}

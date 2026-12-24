package de.fgna.androidllmservice

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the runtime holds. [backends] remembers per model ID what it last ran on. */
internal data class RuntimeState(
    val loadingId: String? = null,
    val loadedId: String? = null,
    val backends: Map<String, String> = emptyMap(),
)

internal class LiteRtRuntime(private val context: Context) : AutoCloseable {
    private data class LoadedModel(val id: String, val engine: Engine, val backend: String)
    private val mutex = Mutex()
    private var loaded: LoadedModel? = null
    private val mutableState = MutableStateFlow(RuntimeState())
    val state: StateFlow<RuntimeState> = mutableState
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var idleUnload: Job? = null

    /** Without [onToken] nothing reaches the client early, so a failed GPU run can always restart on the CPU. */
    suspend fun generate(model: RegisteredModel, prompt: String, onToken: ((String) -> Unit)? = null): GenerationResult {
        val emitted = java.util.concurrent.atomic.AtomicBoolean(false)
        return generateInternal(model, canRetry = { !emitted.get() }) { current ->
            runConversation(current, Contents.of(Content.Text(prompt))) { delta ->
                if (onToken != null) {
                    emitted.set(true)
                    onToken(delta)
                }
            }
        }
    }

    suspend fun generateWithImage(
        model: RegisteredModel,
        prompt: String,
        imagePath: String,
    ): GenerationResult = generateInternal(model) { current ->
        runConversation(
            current,
            Contents.of(
                Content.ImageFile(imagePath),
                Content.Text(prompt),
            ),
        )
    }

    private suspend fun generateInternal(
        model: RegisteredModel,
        canRetry: () -> Boolean = { true },
        block: suspend (LoadedModel) -> String,
    ): GenerationResult = withContext(Dispatchers.IO) {
        idleUnload?.cancel()
        try { mutex.withLock {
            val loadStarted = System.nanoTime()
            val coldStart = loaded?.id != model.id
            if (coldStart) loadPreferredBackend(model)
            val initializationMillis = if (coldStart) elapsedMillis(loadStarted) else 0L
            var current = checkNotNull(loaded)
            val generationStarted = System.nanoTime()
            val response = try {
                block(current)
            } catch (gpuFailure: Throwable) {
                if (!shouldFallbackToCpu(gpuFailure) || current.backend != "GPU" || !canRetry()) throw gpuFailure
                closeLoaded()
                current = loadBackend(model, Backend.CPU(), "CPU")
                showLoaded(current)
                block(current)
            }
            GenerationResult(
                text = response.trim(),
                initializationMillis = initializationMillis,
                generationMillis = elapsedMillis(generationStarted),
                coldStart = coldStart,
                providerId = "on-device",
                modelName = model.displayName,
            )
        } } finally {
            scheduleIdleUnload()
        }
    }

    /** A loaded model holds gigabytes of RAM; release it once no client has used it for a while. */
    private fun scheduleIdleUnload() {
        idleUnload?.cancel()
        idleUnload = idleScope.launch {
            delay(IDLE_UNLOAD_MILLIS)
            mutex.withLock { closeLoaded() }
        }
    }

    private suspend fun runConversation(
        model: LoadedModel,
        contents: Contents,
        onToken: (String) -> Unit = {},
    ): String {
        val conversation = model.engine.createConversation()
        try {
            return suspendCancellableCoroutine { continuation ->
                val output = StringBuilder()
                conversation.sendMessageAsync(
                    contents,
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            val delta = message.toString()
                            output.append(delta)
                            if (continuation.isActive && delta.isNotEmpty()) onToken(delta)
                        }
                        override fun onDone() { if (continuation.isActive) continuation.resume(output.toString()) }
                        override fun onError(throwable: Throwable) {
                            if (continuation.isActive) continuation.resumeWithException(throwable)
                        }
                    },
                )
                continuation.invokeOnCancellation { runCatching { conversation.cancelProcess() } }
            }
        } finally {
            conversation.close()
        }
    }

    /** Waits for running work, then frees the model if it is the loaded one. */
    suspend fun unload(modelId: String) = withContext(Dispatchers.IO) {
        mutex.withLock { if (loaded?.id == modelId) closeLoaded() }
    }

    private fun showLoaded(model: LoadedModel) {
        loaded = model
        mutableState.update { RuntimeState(loadedId = model.id, backends = it.backends + (model.id to model.backend)) }
    }

    private fun loadPreferredBackend(model: RegisteredModel) {
        closeLoaded()
        check(File(model.localPath).isFile) { "Service-owned model file is missing." }
        if (memoryFit(model.sizeBytes, deviceMemory(context)) == MemoryFit.TOO_LARGE) {
            throw ProviderException(ProviderErrorCodes.NOT_ENOUGH_MEMORY, "The model is larger than the memory of this phone.")
        }
        mutableState.update { it.copy(loadingId = model.id) }
        try {
            showLoaded(loadGpuOrCpu(model))
        } finally {
            mutableState.update { it.copy(loadingId = null) }
        }
    }

    private fun loadGpuOrCpu(model: RegisteredModel): LoadedModel {
        val gpu = runCatching { loadBackend(model, Backend.GPU(), "GPU") }
        return gpu.getOrElse { gpuFailure ->
            runCatching { loadBackend(model, Backend.CPU(), "CPU") }.getOrElse { cpuFailure ->
                throw IllegalStateException(
                    "LiteRT-LM failed on GPU and CPU. GPU: ${gpuFailure.message}; CPU: ${cpuFailure.message}",
                    cpuFailure,
                )
            }
        }
    }

    private fun loadBackend(model: RegisteredModel, backend: Backend, name: String): LoadedModel {
        val engine = Engine(
            EngineConfig(
                modelPath = model.localPath,
                backend = backend,
                visionBackend = backend,
                maxNumTokens = 8192,
            ),
        )
        try {
            engine.initialize()
            return LoadedModel(model.id, engine, name)
        } catch (failure: Throwable) {
            runCatching { engine.close() }
            throw failure
        }
    }

    private fun closeLoaded() {
        val current = loaded ?: return
        loaded = null
        mutableState.update { it.copy(loadedId = null) }
        runCatching { current.engine.close() }
    }

    override fun close() { closeLoaded() }

    private companion object { const val IDLE_UNLOAD_MILLIS = 5 * 60_000L }
}

internal fun shouldFallbackToCpu(failure: Throwable): Boolean = failure !is CancellationException

private fun elapsedMillis(startedAtNanos: Long): Long = (System.nanoTime() - startedAtNanos) / 1_000_000

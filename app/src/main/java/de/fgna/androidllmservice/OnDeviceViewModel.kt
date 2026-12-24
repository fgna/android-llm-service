package de.fgna.androidllmservice

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal typealias Tr = (String, String) -> String

/** What the on-device tab needs from storage and runtime. */
internal interface OnDeviceModels {
    val importState: StateFlow<ModelImportState>
    val runtimeState: StateFlow<RuntimeState>
    fun memory(): DeviceMemory
    fun all(): List<RegisteredModel>
    fun current(): RegisteredModel?
    fun startImport(uri: Uri)
    fun acknowledgeImport()
    fun activate(model: RegisteredModel)
    fun rename(model: RegisteredModel, name: String)
    suspend fun remove(model: RegisteredModel)
    suspend fun generate(model: RegisteredModel, prompt: String): GenerationResult
    suspend fun diagnose(model: RegisteredModel): ModelDiagnosticResult
}

private class StoredModels(private val app: Application) : OnDeviceModels {
    private val store = ModelStore(app)
    private val runtime get() = LlmRuntimeProvider.get(app)

    init {
        ModelImports.discardInterrupted(app)
    }

    override val importState = ModelImports.state
    override val runtimeState get() = runtime.state
    override fun memory() = deviceMemory(app)
    override fun all() = store.all()
    override fun current() = store.current()
    override fun startImport(uri: Uri) = ModelImports.start(app, uri)
    override fun acknowledgeImport() = ModelImports.acknowledge()
    override fun activate(model: RegisteredModel) = store.activate(model.id)
    override fun rename(model: RegisteredModel, name: String) = store.rename(model.id, name)
    override suspend fun remove(model: RegisteredModel) {
        runtime.unload(model.id)
        withContext(Dispatchers.IO) { store.remove(model.id) }
    }
    override suspend fun generate(model: RegisteredModel, prompt: String) = runtime.generate(model, prompt)
    override suspend fun diagnose(model: RegisteredModel) = ModelDiagnostics(app).inspect(model)
}

/** State and running work of the on-device tab; both survive rotation. */
internal class OnDeviceViewModel(app: Application, private val source: OnDeviceModels) : AndroidViewModel(app) {
    @Suppress("unused") // Called by the default ViewModel factory.
    constructor(app: Application) : this(app, StoredModels(app))

    var models by mutableStateOf(source.all()); private set
    var current by mutableStateOf(source.current()); private set
    var importing by mutableStateOf<ModelImportState.Running?>(null); private set
    var runtime by mutableStateOf(source.runtimeState.value); private set
    private var memory by mutableStateOf(source.memory())
    /** Null until the owner edits the example prompt. */
    var prompt by mutableStateOf<String?>(null)
    var response by mutableStateOf<String?>(null); private set
    var diagnostic by mutableStateOf<ModelDiagnosticResult?>(null); private set
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var status by mutableStateOf<(Tr) -> String>({ it("Bereit", "Ready") }); private set

    init {
        viewModelScope.launch { source.importState.collect(::showImport) }
        viewModelScope.launch {
            source.runtimeState.collect {
                runtime = it
                memory = source.memory()
            }
        }
    }

    private fun showImport(state: ModelImportState) {
        importing = state as? ModelImportState.Running
        when (state) {
            ModelImportState.Idle -> Unit
            is ModelImportState.Running -> {
                busy = true
                failed = false
                val percent = state.progress?.let { " ${(it * 100).toInt()} %" }.orEmpty()
                status = { it("Modell wird importiert …", "Importing model …") + percent }
            }
            is ModelImportState.Done -> {
                reload()
                finish { it("Modell importiert", "Model imported") }
                source.acknowledgeImport()
            }
            is ModelImportState.Failed -> {
                fail(state.message) { it("Modell konnte nicht importiert werden.", "Model could not be imported.") }
                source.acknowledgeImport()
            }
        }
    }

    fun startImport(uri: Uri) {
        clearResults()
        source.startImport(uri)
    }

    /** Free memory changes while other apps are used. */
    fun refreshMemory() {
        memory = source.memory()
    }

    /** Whether [model] fits; a loaded model already does, and another loaded one is released first. */
    fun memoryFit(model: RegisteredModel): MemoryFit {
        if (runtime.loadedId == model.id) return MemoryFit.OK
        val released = models.firstOrNull { it.id == runtime.loadedId }?.sizeBytes ?: 0
        return memoryFit(model.sizeBytes, memory, released)
    }

    fun rename(model: RegisteredModel, name: String) {
        try {
            source.rename(model, name)
        } catch (invalid: IllegalArgumentException) {
            return fail(invalid.message) { it("Umbenennen fehlgeschlagen", "Renaming failed") }
        }
        reload()
        finish { it("Modell umbenannt", "Model renamed") }
    }

    fun activate(model: RegisteredModel) {
        source.activate(model)
        reload()
        clearResults()
        finish { it("Modell aktiviert", "Model activated") }
    }

    fun remove(model: RegisteredModel) = work({ it("Modell wird entfernt …", "Removing model …") },
        { it("Modell konnte nicht entfernt werden.", "Model could not be removed.") }) {
        withContext(NonCancellable) { source.remove(model) } // Leaving the app must not stop it halfway.
        reload()
        clearResults()
        finish { it("Zentrale Modellkopie entfernt", "Shared model copy removed") }
    }

    fun diagnose(model: RegisteredModel) {
        diagnostic = null
        work({ it("Modelldatei wird geprüft …", "Checking model file …") }, { it("Diagnose fehlgeschlagen", "Diagnostics failed") }) {
            diagnostic = source.diagnose(model)
            finish { it("Diagnose abgeschlossen", "Diagnostics complete") }
        }
    }

    fun generate(model: RegisteredModel, prompt: String) {
        response = null
        work({ it("LiteRT-LM läuft …", "LiteRT-LM running …") }, { it("Inferenz fehlgeschlagen", "Inference failed") }) {
            val result = source.generate(model, prompt)
            response = result.text
            val start = if (result.coldStart) "Cold start" else "Warm"
            finish { "$start · Init ${result.initializationMillis} ms · Generation ${result.generationMillis} ms" }
        }
    }

    private fun work(running: (Tr) -> String, failure: (Tr) -> String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        status = running
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) { // A missing native library is an Error.
                fail(error.message, failure)
            }
        }
    }

    private fun finish(message: (Tr) -> String) {
        busy = false
        failed = false
        status = message
    }

    private fun fail(reason: String?, fallback: (Tr) -> String) {
        busy = false
        failed = true
        status = { tr -> reason ?: fallback(tr) }
    }

    private fun reload() {
        models = source.all()
        current = source.current()
        memory = source.memory()
    }

    private fun clearResults() {
        response = null
        diagnostic = null
    }
}

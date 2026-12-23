package de.fgna.androidllmservice

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal sealed interface ModelImportState {
    data object Idle : ModelImportState
    /** [progress] is null when the source does not report its size. */
    data class Running(val progress: Float?) : ModelImportState
    data class Done(val model: RegisteredModel) : ModelImportState
    data class Failed(val message: String?) : ModelImportState
}

/** Process-scoped so a multi-gigabyte copy survives rotation and never runs on the main thread. */
internal object ModelImports {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow<ModelImportState>(ModelImportState.Idle)
    val state: StateFlow<ModelImportState> = mutableState

    fun start(context: Context, uri: Uri) {
        val previous = mutableState.value
        if (previous is ModelImportState.Running ||
            !mutableState.compareAndSet(previous, ModelImportState.Running(null))) return
        val store = ModelStore(context.applicationContext)
        scope.launch {
            var shownPercent = -1
            mutableState.value = runCatching {
                store.register(uri) { progress ->
                    val percent = progress?.let { (it * 100).toInt() } ?: -1
                    if (percent != shownPercent) {
                        shownPercent = percent
                        mutableState.value = ModelImportState.Running(progress)
                    }
                }
            }.fold({ ModelImportState.Done(it) }, { ModelImportState.Failed(it.message) })
        }
    }

    /** Call from the main thread, like [start]. A killed process can leave gigabytes behind. */
    fun discardInterrupted(context: Context) {
        if (mutableState.value !is ModelImportState.Running) ModelStore(context.applicationContext).discardPartialImports()
    }

    fun acknowledge() {
        val current = mutableState.value
        if (current !is ModelImportState.Running) mutableState.compareAndSet(current, ModelImportState.Idle)
    }
}

package de.fgna.androidllmservice

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
internal fun ModelCard(state: OnDeviceViewModel, tr: Tr) = TabCard(if (state.models.size > 1) tr("Modelle auf diesem Handy", "Models on this phone") else tr("Modell auf diesem Handy", "Model on this phone")) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(state::startImport) }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(state) {
        state.refreshMemory()
        onPauseOrDispose {}
    }

    if (state.models.isEmpty()) {
        Hint(tr("Noch kein Modell. Lade eines herunter und füge es dann hinzu.", "No model yet. Download one, then add it."))
    }
    state.models.forEach { model ->
        key(model.id) {
            ModelEntry(state, model, tr, onRename = { renamingId = model.id }, onRemove = { removingId = model.id })
        }
    }
    state.importing?.let { running ->
        val progress = running.progress
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    if (!state.asking) state.status(tr).takeIf { it.isNotEmpty() }?.let { Hint(it, error = state.failed) }
    state.diagnostic?.let { Hint(diagnosticText(it, tr)) }

    val add = { picker.launch(arrayOf("*/*")) }
    if (state.models.isEmpty()) {
        Button(add, Modifier.fillMaxWidth(), enabled = !state.busy) { Text(tr("Modell hinzufügen", "Add model")) }
    } else {
        SecondaryButton(tr("Modell hinzufügen", "Add model"), Modifier.fillMaxWidth(), enabled = !state.busy, onClick = add)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    RecommendedModels(expandedAtStart = state.models.isEmpty(), tr = tr)

    state.models.firstOrNull { it.id == renamingId }?.let { model ->
        NameDialog(tr("Modell umbenennen", "Rename model"), model.displayName, ModelStore.MAX_NAME_LENGTH, takenText = {
            if (ModelStore.isNameFree(it, model.id, state.models)) null
            else tr("Ein anderes Modell heißt schon so.", "Another model already has this name.")
        }, tr, onDismiss = { renamingId = null }) { name ->
            renamingId = null
            state.rename(model, name)
        }
    }
    state.models.firstOrNull { it.id == removingId }?.let { model ->
        DeleteDialog(tr("Modell entfernen?", "Remove model?"),
            tr("„${model.displayName}“ wird von diesem Handy gelöscht.", "“${model.displayName}” will be deleted from this phone."),
            tr, onDismiss = { removingId = null }) {
            removingId = null
            state.remove(model)
        }
    }
}

@Composable
private fun ModelEntry(state: OnDeviceViewModel, model: RegisteredModel, tr: Tr, onRename: () -> Unit, onRemove: () -> Unit) {
    val active = model.id == state.current?.id
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp)
                .selectable(active, enabled = !state.busy, role = Role.RadioButton) { if (!active) state.activate(model) },
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            RadioButton(selected = active, onClick = null)
            Column {
                Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                Hint(listOfNotNull(model.sizeBytes?.let(::formatSize), modelStateText(model.id, state.runtime, tr)).joinToString(" · "))
            }
        }
        OptionsMenu(model.displayName, tr, enabled = !state.busy, options = listOf(
            Option(tr("Umbenennen", "Rename"), onClick = onRename),
            Option(tr("Modelldatei prüfen", "Check model file")) { state.diagnose(model) },
            Option(tr("Entfernen", "Remove"), onClick = onRemove),
        ))
    }
    memoryText(state.memoryFit(model), tr)?.let { Hint(it, error = true) }
}

internal fun modelStateText(id: String, runtime: RuntimeState, tr: Tr): String? {
    val backend = runtime.backends[id]
    return when (id) {
        runtime.loadingId -> tr("Wird geladen …", "Loading …")
        runtime.loadedId -> tr("Geladen", "Loaded") + " · $backend"
        else -> backend?.let { tr("Zuletzt $it", "Last on $it") }
    }
}

private fun memoryText(fit: MemoryFit, tr: Tr): String? = when (fit) {
    MemoryFit.OK -> null
    MemoryFit.TIGHT -> tr("Wenig Arbeitsspeicher frei. Schließe andere Apps.", "Little memory is free. Close other apps.")
    MemoryFit.TOO_LARGE -> tr("Zu groß für dieses Handy", "Too large for this phone")
}

/** Details matter only if something is wrong. */
private fun diagnosticText(result: ModelDiagnosticResult, tr: Tr): String {
    val fine = result.procFdReadable && result.procFdFirstBytesMatch && (result.declaredSizeBytes ?: -1).let { it < 0 || it == result.descriptorSizeBytes }
    return listOfNotNull(
        if (fine) tr("Die Datei ist lesbar.", "The file is readable.") else tr("Die Datei ist beschädigt oder nicht lesbar.", "The file is damaged or not readable."),
        "ID: ${result.modelId}",
        if (fine) null else "SAF ${result.declaredSizeBytes} · FD ${result.descriptorSizeBytes} · proc ${result.procFdReadable}/${result.procFdFirstBytesMatch} · ${result.firstBytesHex} · ${result.firstMiBSha256}",
    ).joinToString("\n")
}

private fun formatSize(bytes: Long): String = String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)

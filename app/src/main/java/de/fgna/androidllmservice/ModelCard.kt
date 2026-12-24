package de.fgna.androidllmservice

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.fgna.androidllmservice.ui.LlmCompactMeta
import de.fgna.androidllmservice.ui.LlmSectionLabel

@Composable
internal fun ModelCard(state: OnDeviceViewModel, tr: Tr) = TabCard {
    val current = state.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(state::startImport) }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(state) {
        state.refreshMemory()
        onPauseOrDispose {}
    }

    CardTitle(
        tr("Modell", "Model"),
        if (current == null) tr("Nicht konfiguriert", "Not configured") else tr("Zentrale Kopie aktiv", "Shared copy active"),
    )
    if (current == null) {
        Text(tr("Kein Modell importiert.", "No model imported."), style = MaterialTheme.typography.bodyMedium)
        Text(
            tr(
                "Der Service verwaltet eine zentrale lokale .litertlm-Modellkopie für alle Clients.",
                "The service manages one shared local .litertlm model copy for all clients.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        ModelEntry(state, current, tr, onRename = { renamingId = current.id }, onRemove = { removingId = current.id })
    }

    state.importing?.let { running ->
        val progress = running.progress
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }

    val others = state.models.filterNot { it.id == current?.id }
    if (others.isNotEmpty()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LlmSectionLabel(tr("Weitere Modelle", "Other models"))
        others.forEach { other ->
            ModelEntry(state, other, tr, onRename = { renamingId = other.id }, onRemove = { removingId = other.id })
        }
    }

    Button(modifier = Modifier.fillMaxWidth(), enabled = !state.busy, onClick = { picker.launch(arrayOf("*/*")) }) {
        Text(if (current == null) tr("Modell auswählen", "Select model") else tr("Modell hinzufügen", "Add model"))
    }

    RecommendedModels(expandedAtStart = state.models.isEmpty(), tr = tr)

    state.diagnostic?.let {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(diagnosticText(it, tr), style = MaterialTheme.typography.bodySmall)
    }

    state.models.firstOrNull { it.id == renamingId }?.let { model ->
        RenameDialog(model, state.models, tr, onDismiss = { renamingId = null }) { name ->
            renamingId = null
            state.rename(model, name)
        }
    }
    state.models.firstOrNull { it.id == removingId }?.let { model ->
        RemoveDialog(model, tr, onDismiss = { removingId = null }) {
            removingId = null
            state.remove(model)
        }
    }
}

@Composable
private fun ModelEntry(state: OnDeviceViewModel, model: RegisteredModel, tr: Tr, onRename: () -> Unit, onRemove: () -> Unit) {
    val active = model.id == state.current?.id
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(model.displayName, style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
        Text(
            listOfNotNull(model.sizeBytes?.let(::formatSize), modelStateText(model.id, state.runtime, tr)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (active) LlmCompactMeta("ID", model.id)
        memoryText(state.memoryFit(model), tr)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        FlowRow {
            if (!active) TextButton(enabled = !state.busy, onClick = { state.activate(model) }) { Text(tr("Aktivieren", "Activate")) }
            TextButton(enabled = !state.busy, onClick = onRename) { Text(tr("Umbenennen", "Rename")) }
            TextButton(enabled = !state.busy, onClick = onRemove) { Text(tr("Entfernen", "Remove")) }
            if (active) {
                TextButton(enabled = !state.busy, onClick = { state.diagnose(model) }) { Text(tr("Modelldatei prüfen", "Check model file")) }
            }
        }
    }
}

@Composable
private fun RenameDialog(model: RegisteredModel, models: List<RegisteredModel>, tr: Tr, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable(model.id) { mutableStateOf(model.displayName) }
    val taken = !ModelStore.isNameFree(name, model.id, models)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Modell umbenennen", "Rename model")) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.filterNot(Char::isISOControl).take(ModelStore.MAX_NAME_LENGTH) },
                label = { Text(tr("Name", "Name")) },
                singleLine = true,
                isError = taken,
                supportingText = if (taken) {
                    { Text(tr("Ein anderes Modell heißt schon so.", "Another model already has this name.")) }
                } else null,
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !taken, onClick = { onRename(name) }) { Text(tr("Speichern", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

@Composable
private fun RemoveDialog(model: RegisteredModel, tr: Tr, onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Modell entfernen?", "Remove model?")) },
        text = {
            Text(tr("„${model.displayName}“ wird aus dem Service gelöscht. Zum erneuten Nutzen musst du die Datei wieder importieren.",
                "“${model.displayName}” will be deleted from the service. To use it again, you need to import the file again."))
        },
        confirmButton = { TextButton(onClick = onRemove) { Text(tr("Löschen", "Delete")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

internal fun modelStateText(id: String, runtime: RuntimeState, tr: Tr): String {
    val backend = runtime.backends[id]
    return when (id) {
        runtime.loadingId -> tr("Wird geladen …", "Loading …")
        runtime.loadedId -> tr("Geladen", "Loaded") + " · $backend"
        else -> tr("Nicht geladen", "Not loaded") + backend?.let { tr(" · zuletzt $it", " · last on $it") }.orEmpty()
    }
}

private fun memoryText(fit: MemoryFit, tr: Tr): String? = when (fit) {
    MemoryFit.OK -> null
    MemoryFit.TIGHT -> tr("Gerade ist weniger Arbeitsspeicher frei, als das Modell groß ist. Es kann langsam sein oder nicht starten. Schließe andere Apps oder nimm ein kleineres Modell.",
        "Less memory is free right now than the size of the model. It may be slow or fail to start. Close other apps or use a smaller model.")
    MemoryFit.TOO_LARGE -> tr("Das Modell ist größer als der Arbeitsspeicher dieses Handys und kann nicht geladen werden.",
        "The model is larger than the memory of this phone and cannot be loaded.")
}

private fun diagnosticText(result: ModelDiagnosticResult, tr: Tr) = listOf(
    "${tr("SAF-Größe", "SAF size")}: ${result.declaredSizeBytes ?: -1}",
    "${tr("FD-Größe", "FD size")}: ${result.descriptorSizeBytes}",
    "/proc/self/fd ${tr("lesbar", "readable")}: ${result.procFdReadable}",
    "${tr("Erste 1 MiB identisch", "First 1 MiB identical")}: ${result.procFdFirstBytesMatch}",
    "SHA-256 ${tr("erste 1 MiB", "first 1 MiB")}: ${result.firstMiBSha256}",
    "Header: ${result.firstBytesHex}",
).joinToString("\n")

private fun formatSize(bytes: Long): String = String.format("%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)

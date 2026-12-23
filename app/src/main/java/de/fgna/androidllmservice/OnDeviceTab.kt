package de.fgna.androidllmservice

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmCompactMeta
import de.fgna.androidllmservice.ui.LlmHairlineSurface
import de.fgna.androidllmservice.ui.LlmSectionLabel

@Composable
internal fun OnDeviceTab(state: OnDeviceViewModel, tr: Tr) {
    ModelCard(state, tr)
    PromptCard(state, tr)
    OutputCard(state, tr)
    LocalApiCard(tr)
}

@Composable
private fun TabCard(spacing: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) {
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

@Composable
private fun CardTitle(title: String, note: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        LlmSectionLabel(title, modifier = Modifier.weight(1f))
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ModelCard(state: OnDeviceViewModel, tr: Tr) = TabCard {
    val current = state.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(state::startImport) }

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
        Text(current.displayName, style = MaterialTheme.typography.titleMedium)
        current.sizeBytes?.let { LlmCompactMeta(tr("Größe", "Size"), formatSize(it)) }
        LlmCompactMeta("ID", current.id)
    }

    state.importing?.let { running ->
        val progress = running.progress
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }

    val others = state.models.filterNot { it.id == current?.id }
    if (others.isNotEmpty()) {
        LlmSectionLabel(tr("Weitere Modelle", "Other models"))
        others.forEach { other ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(other.displayName, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(enabled = !state.busy, onClick = { state.activate(other) }) { Text(tr("Aktivieren", "Activate")) }
            }
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(modifier = Modifier.weight(1f), enabled = !state.busy, onClick = { picker.launch(arrayOf("*/*")) }) {
            Text(if (current == null) tr("Modell auswählen", "Select model") else tr("Modell hinzufügen", "Add model"))
        }
        if (current != null) {
            OutlinedButton(enabled = !state.busy, onClick = { state.remove(current) }) { Text(tr("Entfernen", "Remove")) }
        }
    }
    if (current != null) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !state.busy, onClick = { state.diagnose(current) }) {
            Text(tr("Modelldatei prüfen", "Check model file"))
        }
    }

    RecommendedModels(expandedAtStart = state.models.isEmpty(), tr = tr)

    state.diagnostic?.let {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(diagnosticText(it, tr), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PromptCard(state: OnDeviceViewModel, tr: Tr) = TabCard {
    val current = state.current
    val prompt = state.prompt ?: tr(
        "Antworte kurz auf Deutsch: Nenne drei Vorteile lokaler LLMs auf einem Smartphone.",
        "Answer briefly in English: Name three advantages of local LLMs on a smartphone.",
    )
    CardTitle("Prompt", if (current == null) tr("Modell erforderlich", "Model required") else tr("Lokale Inferenz", "Local inference"))
    OutlinedTextField(
        value = prompt,
        onValueChange = { state.prompt = it },
        modifier = Modifier.fillMaxWidth(),
        enabled = !state.busy,
        minLines = 5,
        maxLines = 8,
        textStyle = MaterialTheme.typography.bodyMedium,
    )
    Button(
        modifier = Modifier.fillMaxWidth(),
        enabled = current != null && prompt.isNotBlank() && !state.busy,
        onClick = { current?.let { state.generate(it, prompt) } },
    ) { Text(if (state.busy) tr("Läuft …", "Running …") else tr("Lokal ausführen", "Run locally")) }
}

@Composable
private fun OutputCard(state: OnDeviceViewModel, tr: Tr) = TabCard(spacing = 6.dp) {
    val response = state.response
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LlmSectionLabel("Output")
        Text(
            state.status(tr),
            style = MaterialTheme.typography.bodySmall,
            color = when {
                state.failed -> MaterialTheme.colorScheme.error
                response != null -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
    Text(
        when {
            response != null -> response.ifBlank { tr("(Leere Antwort)", "(Empty response)") }
            state.busy -> tr("Inferenz läuft …", "Inference running …")
            else -> tr("Noch keine Antwort.", "No response yet.")
        },
        style = MaterialTheme.typography.bodyMedium,
    )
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

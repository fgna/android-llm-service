package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
internal fun TabCard(spacing: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) {
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

@Composable
internal fun CardTitle(title: String, note: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        LlmSectionLabel(title, modifier = Modifier.weight(1f))
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        enabled = current != null && prompt.isNotBlank() && !state.busy && state.memoryFit(current) != MemoryFit.TOO_LARGE,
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

package de.fgna.androidllmservice

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

@Composable
internal fun OnDeviceTab(state: OnDeviceViewModel, tr: Tr) {
    ModelCard(state, tr)
    if (state.current != null) TryCard(state, tr)
    LocalApiCard(tr)
}

@Composable
private fun TryCard(state: OnDeviceViewModel, tr: Tr) = TabCard(tr("Ausprobieren", "Try it")) {
    val current = state.current
    val prompt = state.prompt ?: tr("Nenne drei Vorteile von KI-Modellen, die direkt auf dem Handy laufen.",
        "Name three advantages of AI models that run directly on the phone.")
    OutlinedTextField(
        value = prompt,
        onValueChange = { state.prompt = it },
        modifier = Modifier.fillMaxWidth(),
        enabled = !state.busy,
        label = { Text(tr("Frage", "Question")) },
        maxLines = 8,
    )
    Button(
        modifier = Modifier.fillMaxWidth(),
        enabled = current != null && prompt.isNotBlank() && !state.busy && state.memoryFit(current) != MemoryFit.TOO_LARGE,
        onClick = { current?.let { state.generate(it, prompt) } },
    ) { Text(tr("Frage stellen", "Ask")) }
    state.response?.let {
        val answer = it.ifBlank { tr("(Leere Antwort)", "(Empty response)") }
        Text(remember(answer) { markdownResponse(answer) }, style = MaterialTheme.typography.bodyLarge)
    }
    if (state.asking) Hint(state.status(tr), error = state.failed)
}

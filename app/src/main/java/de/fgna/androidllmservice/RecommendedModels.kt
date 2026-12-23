package de.fgna.androidllmservice

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmSectionLabel

/** Sizes, licenses and free access were checked on the model pages on 2026-12-23. */
internal enum class RecommendedModel(
    val label: String,
    private val repository: String,
    private val file: String,
    val size: String,
    val license: String,
    val german: String,
    val english: String,
) {
    GEMMA_E2B(
        "Gemma 4 E2B", "gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", "2.5 GB", "Apache-2.0",
        "Guter Einstieg für aktuelle Smartphones", "Good start for recent phones",
    ),
    GEMMA_E4B(
        "Gemma 4 E4B", "gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it.litertlm", "3.5 GB", "Apache-2.0",
        "Gründlicher, aber langsamer und mit mehr Speicherbedarf", "More capable, but slower and needs more memory",
    ),
    QWEN_06B(
        "Qwen3 0.6B", "Qwen3-0.6B", "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm", "0.34 GB", "Apache-2.0",
        "Klein, zum Ausprobieren und für einfache Aufgaben", "Small, for a first try and simple tasks",
    );

    val pageUrl get() = "https://huggingface.co/litert-community/$repository"
    val downloadUrl get() = "$pageUrl/resolve/main/$file?download=true"
}

/** The app itself never downloads anything; both links open in the browser. */
@Composable
internal fun RecommendedModels(expandedAtStart: Boolean, tr: (String, String) -> String) {
    val context = LocalContext.current
    var expanded by rememberSaveable(expandedAtStart) { mutableStateOf(expandedAtStart) }
    if (!expanded) {
        TextButton(onClick = { expanded = true }) { Text(tr("Modellempfehlungen", "Recommended models")) }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LlmSectionLabel(tr("Empfohlene Modelle", "Recommended models"))
        Text(
            tr("Im Browser herunterladen, dann hier auswählen.", "Download in the browser, then select the file here."),
            style = MaterialTheme.typography.bodySmall,
        )
        RecommendedModel.entries.forEach { model ->
            Column {
                Text(model.label, style = MaterialTheme.typography.titleSmall)
                Text(tr(model.german, model.english), style = MaterialTheme.typography.bodySmall)
                Text(
                    tr("${model.size.replace('.', ',')} · Lizenz ${model.license}", "${model.size} · License ${model.license}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { context.browse(model.downloadUrl) }) { Text(tr("Herunterladen", "Download")) }
                    TextButton(onClick = { context.browse(model.pageUrl) }) { Text(tr("Modellseite und Lizenz", "Model page and license")) }
                }
            }
        }
    }
}

private fun Context.browse(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, url, Toast.LENGTH_LONG).show()
    }
}

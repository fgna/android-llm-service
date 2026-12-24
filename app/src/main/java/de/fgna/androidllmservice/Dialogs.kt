package de.fgna.androidllmservice

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Asks for a name; it can only be saved while [takenText] returns null for it. */
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    maxLength: Int,
    takenText: (String) -> String?,
    tr: Tr,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val taken = takenText(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.filterNot(Char::isISOControl).take(maxLength) },
                label = { Text("Name") },
                singleLine = true,
                isError = taken != null,
                supportingText = taken?.let { { Text(it) } },
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && taken == null, onClick = { onSave(name) }) { Text(tr("Übernehmen", "Apply")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

@Composable
internal fun DeleteDialog(title: String, text: String, tr: Tr, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDelete) { Text(tr("Löschen", "Delete")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

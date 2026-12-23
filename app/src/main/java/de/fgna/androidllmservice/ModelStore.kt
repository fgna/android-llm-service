package de.fgna.androidllmservice

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.UUID
import org.json.JSONObject

internal data class RegisteredModel(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long?,
    val localPath: String,
    val id: String = File(localPath).nameWithoutExtension,
)

/**
 * Service-owned model copies, one of which is active.
 *
 * Files are the source of truth: a model exists if `models/<id>.litertlm` exists. Release 1.0
 * stored a single `model.litertlm`, which is simply the model with the ID "model" here.
 */
internal class ModelStore(private val context: Context) {
    private val preferences = context.getSharedPreferences("model_store", Context.MODE_PRIVATE)
    private val directory = File(context.noBackupFilesDir, "models")

    /** Copies the model into private storage and activates it. Blocking; call from an IO thread. */
    fun register(uri: Uri, onProgress: (Float?) -> Unit = {}): RegisteredModel {
        val source = inspectSource(uri)
        directory.mkdirs()
        discardPartialImports()
        source.sizeBytes?.let { required ->
            check(directory.usableSpace > required) {
                "Not enough free storage: the import needs ${required / 1_000_000} MB."
            }
        }
        val id = UUID.randomUUID().toString()
        val temporary = File(directory, id + PART)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Model file is not accessible." }
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        onProgress(source.sizeBytes?.takeIf { it > 0 }?.let { (copied.toFloat() / it).coerceAtMost(1f) })
                    }
                }
            }
            check(temporary.length() > 0L) { "Model file is empty." }
            source.sizeBytes?.let { expected ->
                check(temporary.length() == expected) {
                    "Imported model size differs from source: ${temporary.length()} != $expected"
                }
            }
            check(temporary.renameTo(fileFor(id))) { "Imported model could not be activated." }
        } finally {
            temporary.delete()
        }
        saveNames(names().put(id, source.displayName))
        preferences.edit().putString(KEY_ACTIVE, id).apply()
        return checkNotNull(find(id))
    }

    /** Removes what an interrupted import left behind. Must not run during an import. */
    fun discardPartialImports() {
        directory.listFiles { file -> file.name.endsWith(PART) }?.forEach(File::delete)
    }

    fun all(): List<RegisteredModel> {
        val names = names()
        return directory.listFiles { file -> file.extension == EXTENSION && file.length() > 0L }.orEmpty()
            .map { file ->
                RegisteredModel(
                    uri = Uri.fromFile(file),
                    displayName = names.optString(file.nameWithoutExtension).ifBlank { legacyName(file) },
                    sizeBytes = file.length(),
                    localPath = file.absolutePath,
                )
            }
            .sortedBy { it.displayName.lowercase() }
    }

    fun find(id: String): RegisteredModel? = all().firstOrNull { it.id == id }

    fun current(): RegisteredModel? {
        val models = all()
        val active = preferences.getString(KEY_ACTIVE, null)
        return models.firstOrNull { it.id == active } ?: models.firstOrNull()
    }

    fun activate(id: String) {
        requireNotNull(find(id)) { "Unknown model." }
        preferences.edit().putString(KEY_ACTIVE, id).apply()
    }

    fun remove(id: String) {
        val model = find(id) ?: return
        File(model.localPath).delete()
        saveNames(names().apply { remove(id) })
    }

    private fun fileFor(id: String) = File(directory, "$id.$EXTENSION")

    private fun names(): JSONObject =
        runCatching { JSONObject(preferences.getString(KEY_NAMES, "{}") ?: "{}") }.getOrDefault(JSONObject())

    private fun saveNames(names: JSONObject) {
        preferences.edit().putString(KEY_NAMES, names.toString()).apply()
    }

    private fun legacyName(file: File): String =
        if (file.name == LEGACY_FILE) preferences.getString(KEY_LEGACY_NAME, null) ?: file.name else file.name

    private fun inspectSource(uri: Uri): SourceModel {
        var name: String? = null
        var size: Long? = null
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        val displayName = name ?: uri.lastPathSegment ?: LEGACY_FILE
        require(displayName.endsWith(".$EXTENSION", ignoreCase = true)) { "Please select a .litertlm model file." }
        return SourceModel(displayName, size)
    }

    private data class SourceModel(val displayName: String, val sizeBytes: Long?)

    private companion object {
        const val EXTENSION = "litertlm"
        const val PART = ".part"
        const val LEGACY_FILE = "model.litertlm"
        const val KEY_LEGACY_NAME = "model_name"
        const val KEY_NAMES = "model_names"
        const val KEY_ACTIVE = "active_model"
    }
}

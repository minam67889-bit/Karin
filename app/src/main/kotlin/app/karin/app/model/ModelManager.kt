package app.karin.app.model

import android.content.Context
import android.net.Uri
import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.MessageDigest

@Serializable
data class ModelEntry(
    val id: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val importedAt: Long,
    /** ChatML / LLAMA3 / PLAIN — wrong template = fluent nonsense (D-054). */
    val template: String = "CHATML",
    val contextSize: Int = 4096,
)

/**
 * GGUF files the user brought themselves. No download, no bundled weights: the model licence is
 * between the user and the model author, and this app never ships one (KNOWN_LIMITATIONS L-06).
 *
 * Import copies the file into the app (ChatterUI calls this "Import Model"); loading the picker's
 * file descriptor directly would avoid the copy but keeps an fd alive for the model's lifetime —
 * planned, not done (D-055).
 */
class ModelManager(
    private val context: Context,
    private val store: EncryptedJson,
    val modelsDir: File,
) {
    private val serializer = ListSerializer(ModelEntry.serializer())
    private val manifestName = "models.json"

    fun list(): List<ModelEntry> =
        store.read(manifestName, serializer, emptyList()).sortedByDescending { it.importedAt }

    fun fileFor(entry: ModelEntry): File = File(modelsDir, entry.fileName)

    fun update(entry: ModelEntry) {
        val all = list().map { if (it.id == entry.id) entry else it }
        store.write(manifestName, serializer, all)
    }

    fun delete(entry: ModelEntry) {
        fileFor(entry).delete()
        store.write(manifestName, serializer, list().filterNot { it.id == entry.id })
    }

    /** Copies the picked document, hashing as it goes. Cancellation-safe: temp file is removed. */
    fun import(uri: Uri, displayName: String?, onProgress: (copied: Long, total: Long) -> Unit): Result<ModelEntry> = runCatching {
        require(displayName.isNullOrBlank() || displayName.endsWith(".gguf", ignoreCase = true)) {
            "only .gguf files are supported"
        }
        modelsDir.mkdirs()
        val target = File(modelsDir, (displayName ?: "model-${System.currentTimeMillis()}.gguf").substringAfterLast('/'))
        val tmp = File(modelsDir, target.name + ".part")

        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "cannot open the selected file" }
            tmp.outputStream().use { out ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    copied += read
                    onProgress(copied, -1)
                }
            }
        }
        check(copied > 0) { "the selected file is empty" }
        check(tmp.renameTo(target)) { "could not move the imported model into place" }

        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val entry = ModelEntry(
            id = target.nameWithoutExtension,
            fileName = target.name,
            sha256 = sha,
            sizeBytes = copied,
            importedAt = System.currentTimeMillis(),
        )
        store.write(manifestName, serializer, list().filterNot { it.id == entry.id } + entry)
        entry
    }
}

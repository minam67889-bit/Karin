package app.karin.app.model

import android.content.Context
import android.net.Uri
import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.MessageDigest

/**
 * What a file in the model directory is for. One manager, several kinds: the owner imports a file and
 * the app must not treat a whisper `.bin` as a chat model (or worse, load it into llama.cpp).
 */
enum class ModelKind { LLM, ASR, EMBED }

/** Which model the pipelines use. Kept separate from the entries so deleting a file cannot lie. */
@Serializable
data class ModelPrefs(
    val activeAsr: String? = null,
    val activeLlm: String? = null,
    /** A GGUF embedding model (bge/e5/gte/…); null means search stays keyword-only (D-077). */
    val activeEmbed: String? = null,
)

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
    /** LLM (`.gguf`) or ASR (whisper `.bin`). Defaults to LLM for entries imported before this field. */
    val kind: String = "LLM",
    /** Whisper profiles: "tiny" | "base" | "small" | "medium" | "large-v3-turbo", for the UI only. */
    val profile: String? = null,
) {
    val modelKind: ModelKind get() = runCatching { ModelKind.valueOf(kind) }.getOrDefault(ModelKind.LLM)
    val isMultilingualWhisper: Boolean get() = modelKind == ModelKind.ASR && !fileName.contains(".en.")
}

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
    private val prefsName = "model-prefs.json"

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
        val name = displayName ?: ""
        val isWhisper = name.endsWith(".bin", ignoreCase = true) && !name.contains(".en.", ignoreCase = true)
        require(isWhisper || name.isBlank() || name.endsWith(".gguf", ignoreCase = true)) {
            "expected a .gguf chat model, or a multilingual whisper .bin (English-only .en models are refused)"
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
            kind = if (isWhisper) ModelKind.ASR.name else ModelKind.LLM.name,
            profile = if (isWhisper) whisperProfileOf(target.name) else null,
        )
        store.write(manifestName, serializer, list().filterNot { it.id == entry.id } + entry)
        entry
    }

    fun byKind(kind: ModelKind): List<ModelEntry> = list().filter { it.modelKind == kind }

    fun prefs(): ModelPrefs = store.read(prefsName, ModelPrefs.serializer(), ModelPrefs())

    fun setActiveAsr(id: String?) {
        val current = prefs()
        store.write(prefsName, ModelPrefs.serializer(), current.copy(activeAsr = id))
    }

    fun setActiveEmbed(id: String?) {
        val current = prefs()
        store.write(prefsName, ModelPrefs.serializer(), current.copy(activeEmbed = id))
    }

    fun activeEmbed(): ModelEntry? {
        val wanted = prefs().activeEmbed ?: return null
        return list().firstOrNull { it.id == wanted }
    }

    /**
     * Marks an imported GGUF as the search/embedding model.
     *
     * The kind is part of the entry, not a guess from the file name: a chat model that is quietly used
     * for embeddings produces vectors that rank nonsense, and the owner would have no way to see why.
     * If it was the chat model it stops being one, because one file cannot be both.
     */
    fun promoteToEmbed(id: String) {
        if (list().none { it.id == id }) return
        val updated = list().map {
            when (it.id) {
                id -> it.copy(kind = ModelKind.EMBED.name)
                else -> it
            }
        }
        store.write(manifestName, serializer, updated)
        val current = prefs()
        setActiveEmbed(id)
        if (current.activeLlm == id) setActiveLlm(null)
        if (current.activeAsr == id) setActiveAsr(null)
    }

    fun setActiveLlm(id: String?) {
        val current = prefs()
        store.write(prefsName, ModelPrefs.serializer(), current.copy(activeLlm = id))
    }

    /**
     * The whisper model transcription will use, or null when there is none.
     *
     * An explicit choice wins; otherwise the largest imported model, because a bigger whisper is
     * slower but actually understands accented Persian, and the queue runs when the phone is idle.
     */
    fun activeAsr(): ModelEntry? {
        val wanted = prefs().activeAsr
        val asr = byKind(ModelKind.ASR)
        return asr.firstOrNull { it.id == wanted } ?: asr.maxByOrNull { it.sizeBytes }
    }

    /** "ggml-large-v3-turbo-q5_0.bin" → "large-v3-turbo"; unknown names keep their full name. */
    fun whisperProfileOf(fileName: String): String = listOf("large-v3-turbo", "large-v3", "medium", "small", "base", "tiny")
        .firstOrNull { fileName.contains(it, ignoreCase = true) }
        ?: fileName.substringBeforeLast('.')
}

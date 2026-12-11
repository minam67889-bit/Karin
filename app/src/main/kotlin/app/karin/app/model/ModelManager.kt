package app.karin.app.model

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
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
            // Not "everything that is not whisper is a chat model" (D-092): `bge-m3-q8_0.gguf` was
            // imported as the main model, llama.cpp aborted on it, and a native abort takes the whole
            // process with it — the app simply disappeared for the owner.
            kind = if (isWhisper) ModelKind.ASR.name else guessKind(target.name),
            profile = if (isWhisper) whisperProfileOf(target.name) else null,
        )
        store.write(manifestName, serializer, list().filterNot { it.id == entry.id } + entry)
        app.karin.app.diagnostic.DiagnosticLog.event(
            "MODEL", "imported", "file" to entry.fileName, "kind" to entry.kind,
            "mb" to entry.sizeBytes / (1024 * 1024), "sha" to entry.sha256.take(12),
        )
        entry
    }

    fun byKind(kind: ModelKind): List<ModelEntry> = list().filter { it.modelKind == kind }

    /**
     * Chat or embedding? A GGUF carries no flag we can read before loading it, and the file name is
     * the only evidence at import time. Known embedding families are matched explicitly; everything
     * else is a chat model, and the Models tab lets the owner correct the guess.
     */
    fun guessKind(fileName: String): String {
        val name = fileName.lowercase()
        val embeddingFamilies = listOf(
            "embed", "bge", "e5-", "jina", "nomic", "gte-", "mxbai", "snowflake", "arctic-embed",
        )
        return if (embeddingFamilies.any { it in name }) ModelKind.EMBED.name else ModelKind.LLM.name
    }

    /** Changes what a file is for, and drops it from any active slot it no longer belongs to. */
    fun setKind(entry: ModelEntry, kind: ModelKind) {
        val before = prefs()
        update(entry.copy(kind = kind.name))
        if (before.activeLlm == entry.id && kind != ModelKind.LLM) setActiveLlm(null)
        if (before.activeAsr == entry.id && kind != ModelKind.ASR) setActiveAsr(null)
        if (before.activeEmbed == entry.id && kind != ModelKind.EMBED) setActiveEmbed(null)
    }

    /**
     * Registers a file that was downloaded straight into [modelsDir] (D-081).
     *
     * Same bookkeeping as an import — hash, size, kind — because a downloaded file and a picked file
     * are the same thing to every later step; only the bytes' origin differs.
     */
    fun registerDownloaded(file: File): ModelEntry {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val name = file.name
        val isWhisper = name.endsWith(".bin", ignoreCase = true)
        val entry = ModelEntry(
            id = file.nameWithoutExtension,
            fileName = name,
            sha256 = sha,
            sizeBytes = file.length(),
            importedAt = System.currentTimeMillis(),
            kind = if (isWhisper) ModelKind.ASR.name else guessKind(name),
            profile = if (isWhisper) whisperProfileOf(name) else null,
        )
        store.write(manifestName, serializer, list().filterNot { it.id == entry.id } + entry)
        app.karin.app.diagnostic.DiagnosticLog.event(
            "MODEL", "downloaded file registered", "file" to entry.fileName, "kind" to entry.kind,
            "mb" to entry.sizeBytes / (1024 * 1024), "sha" to entry.sha256.take(12),
        )
        return entry
    }

    /** The display name a document picker knows the file by, if any. */
    fun displayNameOf(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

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

    /**
     * Makes a file the chat model — but only a chat model (D-092).
     *
     * llama.cpp does not return an error on an embedding GGUF, it aborts; Kotlin cannot catch that, so
     * the guard has to be here, before the engine ever sees the path.
     */
    fun setActiveLlm(id: String?): Boolean {
        if (id != null) {
            val entry = list().firstOrNull { it.id == id }
            if (entry != null && entry.modelKind != ModelKind.LLM) {
                app.karin.app.diagnostic.DiagnosticLog.error(
                    "MODEL", "refused a non-chat file as the chat model",
                    null, "file" to entry.fileName, "kind" to entry.kind,
                )
                return false
            }
        }
        val current = prefs()
        store.write(prefsName, ModelPrefs.serializer(), current.copy(activeLlm = id))
        return true
    }

    /**
     * Repairs manifests written by older builds, where every `.gguf` became a chat model (D-092).
     *
     * Runs at startup because the damage is already on disk: the file is imported, it sits in the chat
     * list, and the next person who taps it loses the app.
     */
    fun reclassifyMislabeled(): Int {
        val all = list()
        var fixed = 0
        val updated = all.map { entry ->
            if (entry.modelKind == ModelKind.LLM && guessKind(entry.fileName) == ModelKind.EMBED.name) {
                fixed++
                entry.copy(kind = ModelKind.EMBED.name)
            } else {
                entry
            }
        }
        if (fixed == 0) return 0
        store.write(manifestName, serializer, updated)
        val embedIds = updated.filter { it.modelKind == ModelKind.EMBED }.map { it.id }.toSet()
        if (prefs().activeLlm?.let { it in embedIds } == true) setActiveLlm(null)
        app.karin.app.diagnostic.DiagnosticLog.event(
            "MODEL", "reclassified embedding files that were imported as chat models", "count" to fixed,
        )
        return fixed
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

package app.karin.app.model

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Everything about models in one place (D-081).
 *
 * The three kinds are not interchangeable and the difference is invisible in a file manager, so the
 * screen says what each one does, what file extension it takes, and where to get it. Importing the
 * wrong kind does not fail loudly — it fails later, deep inside native code — which is why the kind is
 * shown, guessed, and overridable.
 */
class ModelsController(
    private val session: AppSession,
    private val scope: CoroutineScope,
    private val modelsDir: File,
) {
    var chat by mutableStateOf(session.models.byKind(ModelKind.LLM))
        private set
    var speech by mutableStateOf(session.models.byKind(ModelKind.ASR))
        private set
    var embedding by mutableStateOf(session.models.byKind(ModelKind.EMBED))
        private set

    var activeChatId by mutableStateOf(session.models.prefs().activeLlm)
        private set
    var activeSpeechId by mutableStateOf(session.models.activeAsr()?.id)
        private set
    var activeEmbedId by mutableStateOf(session.models.activeEmbed()?.id)
        private set

    var importProgress by mutableStateOf<Float?>(null)
        private set
    var downloadProgress by mutableStateOf<Float?>(null)
        private set
    var downloadingName by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    /** Result of the last "load it now" test, in the engine's own words (D-085). */
    var loadReport by mutableStateOf<String?>(null)
        private set
    var loadingSpeech by mutableStateOf(false)
        private set

    /** Free Java heap; a whisper model that does not fit is the most common silent failure. */
    val freeHeapMb: Int get() = runCatching {
        val runtime = Runtime.getRuntime()
        ((runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()) / (1024 * 1024)).toInt()
    }.getOrDefault(-1)

    /** Segments with audio and no text — the number that decides whether a transcribe button can do anything. */
    var pendingSpeech by mutableStateOf(session.transcription.pendingCount())
        private set

    /** Result of the last "transcribe one window" test, in the queue's own words. */
    var transcribeReport by mutableStateOf<String?>(null)
        private set
    var transcribing by mutableStateOf(false)
        private set

    /**
     * Turns one window into text from the Models tab, so "does this model actually work?" can be answered
     * where the model is chosen. Opening the file is not the same as converting speech, and the two got
     * confused on the first real device (D-087).
     */
    fun transcribeOneWindow() {
        if (transcribing) return
        transcribing = true
        transcribeReport = "transcribing one window (this can take a minute on two threads)…"
        session.workScope.launch {
            transcribeReport = runCatching {
                session.transcription.transcribePending(maxWindows = 1).message
            }.getOrElse { it.message ?: "failed" }
            pendingSpeech = session.transcription.pendingCount()
            transcribing = false
            refresh()
        }
    }

    /** Loads the active whisper model right now and reports how long it took or why it failed. */
    fun testSpeechModel() {
        if (loadingSpeech) return
        loadingSpeech = true
        loadReport = "loading…"
        session.workScope.launch {
            loadReport = runCatching { session.transcription.probe() }.getOrElse { it.message ?: "failed" }
            loadingSpeech = false
        }
    }

    val whisperLinked: Boolean get() = app.karin.engine.speech.WhisperAsrEngine.supported()
    val embedLinked: Boolean get() = app.karin.engine.llm.NativeEmbedder.supported()

    fun refresh() {
        pendingSpeech = session.transcription.pendingCount()
        chat = session.models.byKind(ModelKind.LLM)
        speech = session.models.byKind(ModelKind.ASR)
        embedding = session.models.byKind(ModelKind.EMBED)
        activeChatId = session.models.prefs().activeLlm
        activeSpeechId = session.models.activeAsr()?.id
        activeEmbedId = session.models.activeEmbed()?.id
    }

    /** Import from the system file picker, with the file's real name. */
    fun import(uri: Uri) {
        notice = null
        scope.launch {
            importProgress = 0f
            val name = session.models.displayNameOf(uri)
            val result = session.models.import(uri, name) { copied, total ->
                if (total > 0) importProgress = copied.toFloat() / total
                else importProgress = null
            }
            importProgress = null
            result.fold(
                onSuccess = { entry ->
                    notice = "imported ${entry.fileName} as " + entry.modelKind.name.lowercase()
                    when (entry.modelKind) {
                        ModelKind.LLM -> session.models.setActiveLlm(entry.id)
                        ModelKind.ASR -> session.models.setActiveAsr(entry.id)
                        ModelKind.EMBED -> session.models.setActiveEmbed(entry.id)
                    }
                    refresh()
                },
                onFailure = { notice = "import failed: ${it.message}" },
            )
        }
    }

    /** Download straight from a link (Hugging Face and friends). */
    fun download(url: String, fallbackName: String) {
        if (url.isBlank()) {
            notice = "paste an https:// link first"
            return
        }
        val name = url.substringAfterLast('/').substringBefore('?').ifBlank { fallbackName }
        notice = null
        scope.launch {
            downloadingName = name
            downloadProgress = 0f
            val result = ModelDownloader(modelsDir).download(url, name) { received, total ->
                downloadProgress = if (total > 0) received.toFloat() / total else null
                downloadingName = "$name  (${received / (1024 * 1024)} MiB)"
            }
            downloadProgress = null
            downloadingName = null
            result.fold(
                onSuccess = { file ->
                    val entry = session.models.registerDownloaded(file)
                    when (entry.modelKind) {
                        ModelKind.LLM -> session.models.setActiveLlm(entry.id)
                        ModelKind.ASR -> session.models.setActiveAsr(entry.id)
                        ModelKind.EMBED -> session.models.setActiveEmbed(entry.id)
                    }
                    notice = "downloaded and registered ${entry.fileName}"
                    refresh()
                },
                onFailure = { notice = "download failed: ${it.message}" },
            )
        }
    }

    fun use(entry: ModelEntry) {
        when (entry.modelKind) {
            ModelKind.LLM -> {
                // A refused file is a message, never silence: llama.cpp aborts on an embedding GGUF and
                // the owner would only see the app close (D-092).
                if (!session.models.setActiveLlm(entry.id)) {
                    notice = "${entry.fileName} is marked as ${entry.kind.lowercase()} — change its kind first"
                }
            }
            ModelKind.ASR -> session.models.setActiveAsr(entry.id)
            ModelKind.EMBED -> session.models.setActiveEmbed(entry.id)
        }
        refresh()
    }

    /** Override the guess: a file named "something.gguf" is not always a chat model. */
    fun changeKind(entry: ModelEntry, kind: ModelKind) {
        session.models.setKind(entry, kind)
        refresh()
    }

    fun delete(entry: ModelEntry) {
        session.models.delete(entry)
        refresh()
        notice = "deleted ${entry.fileName}"
    }
}

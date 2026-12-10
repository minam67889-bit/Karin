package app.karin.app.capture

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Thin view-state for the recording tab. It owns nothing that outlives the process — the service owns
 * the microphone, the spool owns the bytes — so a configuration change cannot start a second recorder.
 */
class CaptureController(
    private val context: Context,
    private val session: AppSession,
    private val scope: CoroutineScope,
) {
    val state: StateFlow<CaptureState> get() = CaptureBus.state

    var segments by mutableStateOf(session.segments.list())
        private set
    var storageBytes by mutableStateOf(session.segments.totalBytes())
        private set
    var speechMillis by mutableStateOf(session.segments.speakMillis())
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /**
     * Compose state, not a getter (D-082). As a `get()` it read the spool once and the tab kept showing
     * the old number — which is why "new items" looked like they never arrived and the Transcribe
     * button stayed greyed out.
     */
    var pendingTranscription by mutableStateOf(session.transcription.pendingCount())
        private set
    var transcriptCount by mutableStateOf(session.transcripts.list().size)
        private set

    val transcriptionProgress = session.transcription.state

    var transcriptionMessage by mutableStateOf<String?>(null)
        private set

    var settings by mutableStateOf(session.transcriptionSettings.get())
        private set

    /** The model speech is going through, and the last thing it produced — the "is it working?" line. */
    val speechModel: String get() = session.models.activeAsr()?.fileName ?: "no speech model"
    val lastTranscript: String? get() = session.transcripts.list().firstOrNull()?.text
    val lastTranscriptAt: Long? get() = session.transcripts.list().firstOrNull()?.startMs

    init {
        // The service writes segments on a background thread; this is the one place that notices.
        scope.launch {
            CaptureBus.state.map { it.segments }.distinctUntilChanged().collect { refresh() }
        }
        // Self-healing schedule: an install that never touched the switch still gets the hourly queue,
        // and an update that changes the interval replaces the old request (D-085).
        if (session.transcriptionSettings.get().autoTranscribe) TranscriptionWorker.schedule(context)
    }

    fun start() {
        message = null
        CaptureService.start(context)
    }

    fun stop() {
        CaptureService.stop(context)
        refresh()
    }

    fun refresh() {
        segments = session.segments.list()
        pendingTranscription = session.transcription.pendingCount()
        transcriptCount = session.transcripts.list().size
        settings = session.transcriptionSettings.get()
        storageBytes = session.segments.totalBytes()
        speechMillis = session.segments.speakMillis()
    }

    fun delete(id: String) {
        session.segments.delete(id)
        refresh()
    }

    /** Applies the retention rule now instead of waiting for the next recording start. */
    fun purge() {
        val removed = session.segments.purge(System.currentTimeMillis(), CaptureService.RETENTION_MS)
        message = if (removed == 0) "nothing to purge" else "removed $removed segment(s)"
        refresh()
    }

    fun onSegmentSaved() = refresh()

    /**
     * Speech → text, on demand (D-072). Runs on the session scope so it survives leaving the tab; the
     * UI reads the same StateFlow for progress.
     */
    /**
     * The hourly queue on/off. It is no longer "convert continuously while the app is open" — that is
     * what heated the phone and produced nothing (D-085); the button below is the fast path.
     */
    fun setAutoTranscribe(enabled: Boolean) {
        session.transcriptionSettings.update { it.copy(autoTranscribe = enabled) }
        if (enabled) TranscriptionWorker.schedule(context) else TranscriptionWorker.cancel(context)
        settings = session.transcriptionSettings.get()
        message = if (enabled) "the hourly queue is on" else "the hourly queue is off — only the button converts"
    }

    /** Is whisper able to open the chosen model on this phone? Answers in one pass, right now. */
    fun testModel() {
        transcriptionMessage = "loading the model…"
        session.workScope.launch {
            transcriptionMessage = session.transcription.probe()
            refresh()
        }
    }

    /**
     * Writes the numbers on this screen into the diagnostic file (D-088). The owner presses it when
     * something looks wrong, so the log holds the state at that moment instead of only later events.
     */
    fun logSnapshot() {
        val state = CaptureBus.state.value
        val progress = session.transcription.state.value
        app.karin.app.diagnostic.DiagnosticLog.event(
            "SNAPSHOT", "record tab",
            "service" to (if (state.running) "listening" else "stopped"),
            "levelDb" to state.levelDb.toInt(),
            "segmentsRun" to state.segments,
            "segmentsOnDisk" to segments.size,
            "pending" to pendingTranscription,
            "transcripts" to transcriptCount,
            "model" to speechModel,
            "phase" to progress.phase,
            "windows" to progress.windows,
            "loadMs" to progress.loadMs,
            "loadFailures" to progress.loadFailures,
            "freeHeapMb" to progress.freeHeapMb,
            "error" to progress.error,
            "autoTranscribe" to settings.autoTranscribe,
            "language" to settings.language,
            "minWindowMs" to settings.minWindowMs,
        )
        message = "state written to the log"
    }

    /** The hourly queue's last verdict, or a note that it never ran. */
    val workerLastResult: String?
        get() {
            val state = session.transcription.state.value
            return state.message ?: state.error
        }

    /** Force a pass now, regardless of the hourly queue — the button the owner asked for. */
    fun transcribeNow() {
        transcriptionMessage = "loading the model and transcribing…"
        session.workScope.launch {
            val progress = session.transcription.transcribePending(maxWindows = app.karin.app.speech.TranscriptionQueue.MANUAL_WINDOWS)
            transcriptionMessage = progress.message
            refresh()
        }
    }

    fun transcribe() = transcribeNow()

    /** Clears the counters and the message so the next pass starts from zero. */
    fun clearProgress() {
        session.transcription.reset()
        transcriptionMessage = null
        message = null
        refresh()
    }

    /** Language hint for whisper: "auto" by default, or fa/en when the owner knows better. */
    fun setLanguage(language: String) {
        session.transcriptionSettings.update { it.copy(language = language) }
        settings = session.transcriptionSettings.get()
        transcriptionMessage = "language: $language (applies to the next window)"
    }

    fun setMinWindowMs(ms: Int) {
        session.transcriptionSettings.update { it.copy(minWindowMs = ms.coerceIn(1_000, 10_000)) }
        settings = session.transcriptionSettings.get()
    }
}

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

    /** Segments parked after three failed attempts: the ones that used to look "dropped" (D-089). */
    var parked by mutableStateOf(session.segments.parkedCount())
        private set

    /** True when the current settings are the fast profile (12 s windows, four threads). */
    val fastProfile: Boolean
        get() = settings.threads >= 4 && settings.maxWindowMs <= 12_000

    val transcriptionProgress = session.transcription.state

    var transcriptionMessage by mutableStateOf<String?>(null)
        private set

    /** The previous pass as it was written to disk, so "it finished" survives a tab switch (D-090). */
    var lastRun by mutableStateOf(session.transcriptionRuns.last())
        private set

    var settings by mutableStateOf(session.transcriptionSettings.get())
        private set

    // ── recognition server (D-092) ───────────────────────────────────────────
    /** The two fields the owner types. Kept as Compose state so typing cannot be overwritten by a refresh. */
    var remoteUrl by mutableStateOf(session.transcriptionSettings.get().remote.url)
        private set
    var remoteToken by mutableStateOf(session.transcriptionSettings.get().remote.token)
        private set

    /** What the last "Test server" said, in words. Null until it has been pressed once. */
    var serverStatus by mutableStateOf<String?>(null)
        private set

    /** True when recognition is going to the server rather than to whisper on this phone. */
    val usingServer: Boolean get() = settings.remote.usable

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
        parked = session.segments.parkedCount()
        lastRun = session.transcriptionRuns.last()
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

    /**
     * Stop after the window in flight (D-090). Whisper's native decode cannot be interrupted mid-file, and
     * saying "stopped" while it kept the CPU would be a lie — so the label says exactly that.
     */
    fun stopTranscription() {
        session.transcription.requestStop()
        transcriptionMessage = "stopping after the current window…"
    }

    /** Continue where the stop left off; the queue recomputes the pending windows from disk. */
    fun resumeTranscription() {
        if (pendingTranscription == 0) {
            transcriptionMessage = "nothing to resume — no audio is waiting"
            return
        }
        transcribeNow()
    }

    fun transcribe() = transcribeNow()

    /**
     * Speed profile. "Fast" is 12 s windows on four threads; "Careful" is 25 s on two. The labels say what
     * changes, because "speed vs battery" is the only real trade-off this queue has (D-089).
     */
    fun setFastMode(fast: Boolean) {
        session.transcriptionSettings.update {
            if (fast) it.copy(maxWindowMs = 12_000, threads = 4) else it.copy(maxWindowMs = 25_000, threads = 2)
        }
        settings = session.transcriptionSettings.get()
        message = if (fast) "fast profile: 12 s windows, 4 threads" else "careful profile: 25 s windows, 2 threads"
    }

    /** Thorough mode: up to three decodes per window, best kept (D-094). */
    val thorough: Boolean get() = settings.thorough

    fun setThorough(on: Boolean) {
        session.transcriptionSettings.update { it.copy(thorough = on) }
        settings = session.transcriptionSettings.get()
        message = if (on) {
            "thorough: every window is decoded up to three times and the best one is kept"
        } else {
            "single decode: extra passes only when the first one looks unsure"
        }
        app.karin.app.diagnostic.DiagnosticLog.event("SPEECH", "thorough mode changed", "on" to on)
    }

    /** Gives the parked segments another chance — the button that answers "why did these never convert?". */
    fun retryParked() {
        val count = session.segments.retryFailed()
        parked = session.segments.parkedCount()
        refresh()
        message = if (count == 0) "nothing was parked" else "$count segment(s) will be tried again"
    }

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

    // ── recognition server (D-092) ───────────────────────────────────────────

    fun editRemoteUrl(value: String) { remoteUrl = value }

    fun editRemoteToken(value: String) { remoteToken = value }

    /**
     * Saves the address/token and switches recognition to the server (or back to whisper).
     *
     * The cached engine is dropped on every change: keeping it would mean a pass that says "server" in
     * the settings while whisper is still the thing decoding — the exact class of lie this project keeps
     * having to remove.
     */
    fun applyServer(enabled: Boolean) {
        val current = session.transcriptionSettings.get().remote
        val next = current.copy(enabled = enabled, url = remoteUrl.trim(), token = remoteToken.trim())
        if (enabled) {
            val problem = next.problem()
            if (problem != null) {
                serverStatus = problem
                message = problem
                return
            }
        }
        session.transcriptionSettings.update { it.copy(remote = next) }
        session.transcription.release()
        settings = session.transcriptionSettings.get()
        remoteUrl = next.url
        remoteToken = next.token
        serverStatus = if (enabled) "server: ${next.host} · ${next.model}" else "whisper on this phone"
        message = serverStatus
        app.karin.app.diagnostic.DiagnosticLog.event(
            "SPEECH", "server settings applied",
            "enabled" to enabled, "host" to next.host, "model" to next.model, "denoise" to next.denoise,
        )
    }

    /** `GET /health` on the server, or the model load when there is no server. Never silent. */
    fun testServer() {
        serverStatus = "asking ${settings.remote.host}…"
        session.workScope.launch {
            val verdict = session.transcription.probe()
            serverStatus = verdict
            transcriptionMessage = verdict
            refresh()
        }
    }
}

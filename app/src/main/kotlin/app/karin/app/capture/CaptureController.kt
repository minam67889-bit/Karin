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

    /** Segment count waiting for whisper; refreshed with the list so the tab never lies about work. */
    val pendingTranscription: Int get() = session.transcription.pendingCount()

    val transcriptionProgress = session.transcription.state

    var transcriptionMessage by mutableStateOf<String?>(null)
        private set

    init {
        // The service writes segments on a background thread; this is the one place that notices.
        scope.launch {
            CaptureBus.state.map { it.segments }.distinctUntilChanged().collect { refresh() }
        }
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
    fun transcribe() {
        transcriptionMessage = null
        scope.launch {
            val progress = session.transcription.transcribePending()
            transcriptionMessage = progress.message
            refresh()
        }
    }
}

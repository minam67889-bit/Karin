package app.karin.app.capture

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The recording state has to be observable by the UI *and* by the foreground service, and the two
 * only share the app process. A process-wide StateFlow is smaller than a binder and cannot leak a
 * context.
 */
data class CaptureState(
    val running: Boolean = false,
    val levelDb: Double = -90.0,
    val inSpeech: Boolean = false,
    val noiseFloorDb: Double = -60.0,
    val segments: Int = 0,
    val startedAtMs: Long? = null,
    val lastSegmentId: String? = null,
    val error: String? = null,
)

object CaptureBus {
    private val _state = MutableStateFlow(CaptureState())
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    fun update(block: (CaptureState) -> CaptureState) = _state.update(block)

    fun fail(message: String) = _state.update { it.copy(running = false, error = message) }

    fun reset() = _state.update { CaptureState() }
}

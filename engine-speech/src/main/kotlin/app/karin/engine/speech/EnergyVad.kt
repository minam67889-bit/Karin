package app.karin.engine.speech

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Why a segment ended — recorded, not inferred afterwards (D-064, taken from Mycelia's design).
 * The reason decides what happens next: `SILENCE` means the turn is probably complete, `MAX_LEN`
 * means the speaker never paused and the cut is arbitrary, `MANUAL_STOP` means the user did it.
 */
public enum class BoundaryReason { SILENCE, MAX_LEN, INTERRUPTION, MANUAL_STOP }

public sealed interface VadEvent {
    public data class SpeechStart(val atMs: Long) : VadEvent
    public data class SpeechEnd(
        val startMs: Long,
        val endMs: Long,
        val reason: BoundaryReason,
        val peakDb: Double,
    ) : VadEvent
}

public data class VadResult(val levelDb: Double, val inSpeech: Boolean, val events: List<VadEvent>)

/**
 * Energy + adaptive-noise-floor detector. Deliberately not a model: it runs in a foreground service
 * all day, so it has to be a few multiplications per frame and it has to be unit-testable without a
 * device. Silero VAD (ONNX) replaces it behind the same API once the AAR exists
 * (`docs/AUDIO_PIPELINE.md` §1).
 *
 * Silence is measured **relative** to the room, not against a fixed dB value: a quiet bedroom and a
 * fridge humming at -50 dBFS must both work, which is what the noise floor tracks.
 *
 * Not a WAV/OGG taper: PCM in, segments out. Compression belongs to the spool, not here.
 */
public class EnergyVad(
    public val sampleRate: Int = 16_000,
    public val frameMs: Int = 30,
    /**
     * −45 dBFS, not −38 (D-091). A measured FLEURS Persian clip that people transcribe correctly peaks at
     * −42 dBFS; at −38 it counted as silence, so a soft-spoken sentence never became a segment and the app
     * showed "nothing waiting". The relative floor (+9 dB over the room) still keeps a noisy room quiet.
     */
    public val absoluteThresholdDb: Double = -45.0,
    private val marginDb: Double = 9.0,
    private val hangoverMs: Long = 600,
    private val maxSegmentMs: Long = 60_000,
    private val floorAdapt: Double = 0.05,
) {
    public val frameSamples: Int = sampleRate * frameMs / 1000

    private var floorDb: Double = INITIAL_FLOOR_DB
    private var inSpeech: Boolean = false
    private var speechStartMs: Long = 0
    private var lastVoiceMs: Long = 0
    private var peakDb: Double = MIN_DB

    /** Current estimate of the room, exposed for the status screen and for tests. */
    public val noiseFloorDb: Double get() = floorDb

    public fun accept(frame: ShortArray, atMs: Long): VadResult {
        val level = levelDb(frame)
        val events = mutableListOf<VadEvent>()
        val threshold = max(absoluteThresholdDb, floorDb + marginDb)
        val voiced = level > threshold

        if (!inSpeech) {
            if (!voiced) floorDb += floorAdapt * (level - floorDb)
            if (voiced) {
                inSpeech = true
                speechStartMs = atMs
                lastVoiceMs = atMs
                peakDb = level
                events += VadEvent.SpeechStart(atMs)
            }
        } else {
            if (level > peakDb) peakDb = level
            if (voiced) lastVoiceMs = atMs
            val duration = atMs - speechStartMs
            val silentFor = atMs - lastVoiceMs

            if (duration >= maxSegmentMs) {
                // A monologue must not become one 40-minute segment: cut, and keep recording.
                events += VadEvent.SpeechEnd(speechStartMs, atMs, BoundaryReason.MAX_LEN, peakDb)
                speechStartMs = atMs
                lastVoiceMs = atMs
                peakDb = level
                events += VadEvent.SpeechStart(atMs)
            } else if (silentFor >= hangoverMs) {
                // The segment ends where the voice ended, not where the hangover expired: charging
                // 600 ms of silence to every utterance would inflate both durations and storage.
                val end = lastVoiceMs + frameMs
                events += VadEvent.SpeechEnd(speechStartMs, end, BoundaryReason.SILENCE, peakDb)
                inSpeech = false
                floorDb += floorAdapt * (level - floorDb)
            }
        }
        return VadResult(level, inSpeech, events)
    }

    /** -90 dBFS floor so log(0) never becomes -Infinity in a StateFlow. */
    private fun levelDb(frame: ShortArray): Double {
        if (frame.isEmpty()) return MIN_DB
        var sum = 0.0
        for (s in frame) {
            val v = s.toDouble()
            sum += v * v
        }
        val rms = sqrt(sum / frame.size)
        if (rms < 1.0) return MIN_DB
        return max(MIN_DB, 20.0 * log10(rms / Short.MAX_VALUE))
    }

    private companion object {
        const val MIN_DB = -90.0
        const val INITIAL_FLOOR_DB = -60.0
    }
}

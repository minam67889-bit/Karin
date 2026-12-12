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
    // Tuned for far-field room capture (1.5–4 m): -52 dBFS catches soft Persian speech without
    // triggering on digital silence; hysteresis prevents chopping mid-word fricatives.
    public val absoluteThresholdDb: Double = -52.0,
    private val marginDb: Double = 6.5,
    private val closeMarginDb: Double = 3.5,
    private val hangoverMs: Long = 750,
    private val maxSegmentMs: Long = 60_000,
    private val floorAdapt: Double = 0.05,
    private val floorRiseAdapt: Double = 0.008,
    private val minOnsetFrames: Int = 2,
) {
    public val frameSamples: Int = sampleRate * frameMs / 1000

    private var floorDb: Double = INITIAL_FLOOR_DB
    private var inSpeech: Boolean = false
    private var speechStartMs: Long = 0
    private var lastVoiceMs: Long = 0
    private var peakDb: Double = MIN_DB
    private var onsetCount: Int = 0
    private var onsetStartMs: Long = 0
    private var hpPrevX: Double = 0.0
    private var hpPrevY: Double = 0.0

    /** Current estimate of the room, exposed for the status screen and for tests. */
    public val noiseFloorDb: Double get() = floorDb

    public fun reset() {
        floorDb = INITIAL_FLOOR_DB
        inSpeech = false
        onsetCount = 0
        peakDb = MIN_DB
        hpPrevX = 0.0
        hpPrevY = 0.0
    }

    public fun accept(frame: ShortArray, atMs: Long): VadResult {
        val level = levelDb(frame)
        val events = mutableListOf<VadEvent>()
        val openThreshold = max(absoluteThresholdDb, floorDb + marginDb)
        val closeThreshold = max(absoluteThresholdDb - 3.0, floorDb + closeMarginDb)
        val voiced = if (inSpeech) level > closeThreshold else level > openThreshold

        if (!inSpeech) {
            if (voiced) {
                if (onsetCount == 0) onsetStartMs = atMs
                onsetCount++
                if (onsetCount >= minOnsetFrames) {
                    inSpeech = true
                    speechStartMs = onsetStartMs
                    lastVoiceMs = atMs
                    peakDb = level
                    onsetCount = 0
                    events += VadEvent.SpeechStart(speechStartMs)
                }
            } else {
                onsetCount = 0
                // Asymmetric adaptation: drop fast when the room quiets, rise very slowly so a
                // distant speaker just below margin is not swallowed into the noise floor.
                val rate = if (level < floorDb) floorAdapt else floorRiseAdapt
                floorDb += rate * (level - floorDb)
            }
        } else {
            if (level > peakDb) peakDb = level
            if (voiced) lastVoiceMs = atMs
            val duration = atMs - speechStartMs
            val silentFor = atMs - lastVoiceMs

            if (duration >= maxSegmentMs) {
                events += VadEvent.SpeechEnd(speechStartMs, atMs, BoundaryReason.MAX_LEN, peakDb)
                speechStartMs = atMs
                lastVoiceMs = atMs
                peakDb = level
                events += VadEvent.SpeechStart(atMs)
            } else if (silentFor >= hangoverMs) {
                // The segment ends where the voice ended plus one frame, not where the hangover expired:
                // charging 750 ms of silence to every utterance inflates each segment, its storage and the
                // decoder's work (the decision the audit patch dropped, restored deliberately).
                val end = (lastVoiceMs + frameMs).coerceAtMost(atMs)
                events += VadEvent.SpeechEnd(speechStartMs, end, BoundaryReason.SILENCE, peakDb)
                inSpeech = false
                val rate = if (level < floorDb) floorAdapt else floorRiseAdapt
                floorDb += rate * (level - floorDb)
            }
        }
        return VadResult(level, inSpeech, events)
    }

    /**
     * -90 dBFS floor with a 1st-order ~85 Hz high-pass filter so DC offset, table rumble and AC hum
     * cannot inflate the room floor and mask distant voices.
     */
    private fun levelDb(frame: ShortArray): Double {
        if (frame.isEmpty()) return MIN_DB
        val alpha = 0.967 // ~85 Hz at 16 kHz (gentle DC/rumble removal at higher rates too)
        var sum = 0.0
        for (s in frame) {
            val x = s.toDouble()
            val y = alpha * (hpPrevY + x - hpPrevX)
            hpPrevX = x
            hpPrevY = y
            sum += y * y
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

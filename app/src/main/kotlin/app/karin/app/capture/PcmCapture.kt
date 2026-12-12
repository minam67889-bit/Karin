package app.karin.app.capture

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import app.karin.app.diagnostic.DiagnosticLog
import app.karin.engine.speech.BoundaryReason
import app.karin.engine.speech.EnergyVad
import app.karin.engine.speech.VadEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The always-on microphone loop (D-066). Runs in a foreground service, reads 16 kHz mono PCM, feeds
 * the VAD and writes only **speech** to the encrypted spool.
 *
 * An idle hour costs a few multiplications per frame and zero bytes on disk; silence is never
 * buffered, and a burst shorter than [MIN_SPEECH_MS] never becomes a segment. When the user stops
 * the recording mid-sentence the open buffer is still saved, with `MANUAL_STOP` as the boundary
 * reason — losing half a sentence because the button was pressed is not acceptable.
 */
class PcmCapture(
    private val spool: SegmentSpool,
    private val vad: EnergyVad = EnergyVad(),
    private val onLevel: (levelDb: Double, inSpeech: Boolean, floorDb: Double) -> Unit,
    private val onSegment: (SegmentRecord) -> Unit,
) {
    @Volatile private var record: AudioRecord? = null

    /** Called from the service's stop path so a blocked `read()` returns instead of waiting. */
    fun stop() {
        runCatching { record?.stop() }
    }

    @SuppressLint("MissingPermission") // the service verifies RECORD_AUDIO before starting
    suspend fun run(): Result<Int> = withContext(Dispatchers.IO) {
        val recorder = openRecorder()
            ?: return@withContext Result.failure(IllegalStateException("microphone unavailable (busy or missing)"))
        record = recorder

        // The device decides the rate, not the request: several OEMs answer a 16 kHz request with
        // 48 kHz anyway (D-091). Everything below — the VAD frame size, the resampling, and the rate
        // written next to the segment — follows what actually arrived. The old code wrote
        // `vad.sampleRate` unconditionally, which turned every utterance into one-third-speed audio and
        // made a good model produce a confident, entirely different sentence.
        val deviceRate = recorder.sampleRate.takeIf { it > 0 } ?: vad.sampleRate
        val frameSamples = (deviceRate * vad.frameMs / 1000).coerceAtLeast(vad.frameSamples)
        DiagnosticLog.event(
            "AUDIO", "recorder opened",
            "requestedHz" to vad.sampleRate,
            "deviceHz" to deviceRate,
            "resampled" to (deviceRate != AudioRate.WHISPER_RATE),
            "frameSamples" to frameSamples,
        )

        val frame = ShortArray(frameSamples)
        var openStartMs = 0L
        var openPeakDb = -90.0
        var buffer: MutableList<ShortArray>? = null
        // 300 ms pre-roll ring buffer so soft Persian onset consonants (س، ش، چ، ف، پ) are never clipped
        // before the VAD confirms speech.
        val preRollMaxFrames = (PRE_ROLL_MS / vad.frameMs).coerceAtLeast(4)
        val preRoll = ArrayDeque<ShortArray>(preRollMaxFrames + 1)
        var lastAtMs = 0L
        var lastLevelPush = 0L
        var saved = 0
        val startedAt = SystemClock.elapsedRealtime()

        fun persist(startMs: Long, endMs: Long, reason: BoundaryReason, peakDb: Double): Boolean {
            val collected = buffer ?: return false
            buffer = null
            if (endMs - startMs < MIN_SPEECH_MS) return false
            val raw = flatten(collected)
            if (raw.isEmpty()) return false
            // A segment whose sample count disagrees with its own timestamps is a recorder bug, not a
            // quiet room: say so in the log instead of handing whisper audio that lies about its rate.
            if (!AudioRate.looksConsistent(raw.size, deviceRate, endMs - startMs)) {
                DiagnosticLog.error(
                    "AUDIO", "segment audio and its timestamps disagree", null,
                    "samples" to raw.size,
                    "deviceHz" to deviceRate,
                    "measuredMs" to AudioRate.durationMs(raw.size, deviceRate),
                    "declaredMs" to (endMs - startMs),
                    "reason" to reason.name,
                )
            }
            // whisper has no resampler of its own; bring the audio to 16 kHz once, here.
            // Apply gentle 80 Hz high-pass + bounded RMS gain (max +18 dB) so distant speakers reach
            // Whisper's sweet spot without distorting spectral shape used by VoiceFeatures.
            val resampled = AudioRate.toWhisperRate(raw, deviceRate)
            val pcm = conditionFarField(resampled, AudioRate.WHISPER_RATE)
            val record = spool.save(
                pcm = pcm,
                startMs = startMs,
                endMs = endMs,
                reason = reason.name,
                peakDb = peakDb,
                sampleRate = AudioRate.WHISPER_RATE,
            )
            saved++
            onSegment(record)
            return true
        }

        try {
            recorder.startRecording()
            while (isActive) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) continue
                lastAtMs = SystemClock.elapsedRealtime() - startedAt
                // A short read (or a device rate larger than the buffer) must not feed the VAD a frame
                // padded with silence, which would drag the level down and lose speech.
                val chunk = if (read == frame.size) frame else frame.copyOf(read)
                val result = vad.accept(chunk, lastAtMs)

                val now = SystemClock.elapsedRealtime()
                if (now - lastLevelPush > LEVEL_PUSH_MS) {
                    lastLevelPush = now
                    onLevel(result.levelDb, result.inSpeech, vad.noiseFloorDb)
                }

                val copy = frame.copyOf(read)
                for (event in result.events) {
                    when (event) {
                        is VadEvent.SpeechStart -> {
                            val seeded = mutableListOf<ShortArray>()
                            val preRollMs = preRoll.size.toLong() * vad.frameMs
                            seeded.addAll(preRoll)
                            preRoll.clear()
                            buffer = seeded
                            openStartMs = (event.atMs - preRollMs).coerceAtLeast(0L)
                            openPeakDb = result.levelDb
                        }
                        is VadEvent.SpeechEnd -> {
                            persist(openStartMs, event.endMs, event.reason, event.peakDb)
                        }
                    }
                }
                if (result.inSpeech) {
                    buffer?.add(copy)
                    if (result.levelDb > openPeakDb) openPeakDb = result.levelDb
                } else {
                    if (preRoll.size >= preRollMaxFrames) preRoll.removeFirst()
                    preRoll.addLast(copy)
                }
            }
            Result.success(saved)
        } catch (ce: CancellationException) {
            // Not an error: the user (or the system) stopped us. The open buffer is still flushed.
            persist(openStartMs, lastAtMs, BoundaryReason.MANUAL_STOP, openPeakDb)
            Result.success(saved)
        } catch (t: Throwable) {
            persist(openStartMs, lastAtMs, BoundaryReason.INTERRUPTION, openPeakDb)
            Result.failure(t)
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            record = null
        }
    }

    private fun flatten(parts: List<ShortArray>): ShortArray {
        val total = parts.sumOf { it.size }
        val out = ShortArray(total)
        var offset = 0
        for (part in parts) {
            System.arraycopy(part, 0, out, offset, part.size)
            offset += part.size
        }
        return out
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            vad.sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        // VOICE_RECOGNITION keeps the platform's AGC off the signal, which the VAD depends on;
        // UNPROCESSED would be better still but is not implemented on every OEM (Huawei included).
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(vad.sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val bufferBytes = maxOf(minBuffer * 2, vad.frameSamples * 2 * 8, 48_000 * 2)
        // Prefer VOICE_RECOGNITION (flat response, no aggressive OEM noise-gate), fall back to MIC
        // and CAMCORDER (often better far-field sensitivity on Huawei/EMUI devices).
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.CAMCORDER,
        )
        for (source in sources) {
            val built = runCatching {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }.getOrNull()
            if (built != null) return built
        }
        return null
    }

    /**
     * Removes DC/table rumble below ~80 Hz and applies bounded linear gain targeting -20 dBFS RMS
     * (capped at +18 dB and -1 dBFS peak ceiling). Linear scaling preserves MFCC envelope ratios for
     * speaker identification while lifting distant speakers out of Whisper's low-SNR floor.
     */
    private fun conditionFarField(pcm: ShortArray, sampleRate: Int): ShortArray {
        if (pcm.isEmpty()) return pcm
        val rc = 1.0 / (2.0 * Math.PI * 80.0)
        val dt = 1.0 / sampleRate
        val alpha = rc / (rc + dt)
        val filtered = DoubleArray(pcm.size)
        var prevX = 0.0
        var prevY = 0.0
        var sumSq = 0.0
        var peak = 0.0
        for (i in pcm.indices) {
            val x = pcm[i].toDouble()
            val y = alpha * (prevY + x - prevX)
            prevX = x
            prevY = y
            filtered[i] = y
            sumSq += y * y
            val ay = kotlin.math.abs(y)
            if (ay > peak) peak = ay
        }
        val rms = kotlin.math.sqrt(sumSq / pcm.size)
        if (rms < 8.0 || peak < 16.0) return pcm
        val targetRms = Short.MAX_VALUE * 0.10 // -20 dBFS
        val maxGain = 7.94                     // +18 dB ceiling to avoid amplifying pure room hiss
        val peakSafeGain = (Short.MAX_VALUE * 0.89) / peak
        val gain = (targetRms / rms).coerceIn(0.5, minOf(maxGain, peakSafeGain))
        return ShortArray(pcm.size) { i ->
            (filtered[i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private companion object {
        const val MIN_SPEECH_MS = 250L
        const val LEVEL_PUSH_MS = 120L
        const val PRE_ROLL_MS = 300
    }
}

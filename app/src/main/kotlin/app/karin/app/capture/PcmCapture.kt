package app.karin.app.capture

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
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

        val frame = ShortArray(vad.frameSamples)
        var openStartMs = 0L
        var openPeakDb = -90.0
        var buffer: MutableList<ShortArray>? = null
        var lastAtMs = 0L
        var lastLevelPush = 0L
        var saved = 0
        val startedAt = SystemClock.elapsedRealtime()

        fun persist(startMs: Long, endMs: Long, reason: BoundaryReason, peakDb: Double): Boolean {
            val collected = buffer ?: return false
            buffer = null
            if (endMs - startMs < MIN_SPEECH_MS) return false
            val pcm = flatten(collected)
            if (pcm.isEmpty()) return false
            val record = spool.save(
                pcm = pcm,
                startMs = startMs,
                endMs = endMs,
                reason = reason.name,
                peakDb = peakDb,
                sampleRate = vad.sampleRate,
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
                val result = vad.accept(frame, lastAtMs)

                val now = SystemClock.elapsedRealtime()
                if (now - lastLevelPush > LEVEL_PUSH_MS) {
                    lastLevelPush = now
                    onLevel(result.levelDb, result.inSpeech, vad.noiseFloorDb)
                }

                for (event in result.events) {
                    when (event) {
                        is VadEvent.SpeechStart -> {
                            buffer = mutableListOf()
                            openStartMs = event.atMs
                            openPeakDb = result.levelDb
                        }
                        is VadEvent.SpeechEnd -> {
                            persist(event.startMs, event.endMs, event.reason, event.peakDb)
                        }
                    }
                }
                if (result.inSpeech) {
                    buffer?.add(frame.copyOf(read))
                    if (result.levelDb > openPeakDb) openPeakDb = result.levelDb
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
        return runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuffer * 2, vad.frameSamples * 2 * 8))
                .build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull()
    }

    private companion object {
        const val MIN_SPEECH_MS = 250L
        const val LEVEL_PUSH_MS = 200L
    }
}

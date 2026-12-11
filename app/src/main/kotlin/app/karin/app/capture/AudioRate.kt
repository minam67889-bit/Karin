package app.karin.app.capture

import kotlin.math.abs

/**
 * Sample-rate arithmetic for the capture path (D-088).
 *
 * Why this exists: `AudioRecord` is *asked* for 16 kHz and the old code then wrote
 * `sampleRate = vad.sampleRate` — the rate it wanted, not the rate it got. When a device hands back
 * 48 kHz (Huawei and several MediaTek configurations do), every second of speech was written as three
 * seconds' worth of samples while the record claimed 16 kHz, so whisper played it at one third speed.
 * A good model on three-times-slow audio does not produce a bad transcript, it produces a *confident
 * different sentence* — measured: «دین اصلی مردم مولداوی مسیحیت ارتدکس است» became "PYM JBZ".
 *
 * So three small rules follow from that:
 * * the rate written next to a segment is the rate the recorder reported, never the requested one;
 * * anything that is not 16 kHz is resampled once, on the way in, because whisper has no resampler;
 * * a segment whose sample count disagrees with its own timestamps is a bug we can see, and
 *   [looksConsistent] is what makes it visible instead of silent.
 */
object AudioRate {

    /** whisper.cpp requires exactly this; its `whisper_full` refuses anything else. */
    const val WHISPER_RATE: Int = 16_000

    /** 10 % — wide enough for a start/end timestamp rounded at a segment boundary, narrow enough
     *  to catch a factor-of-three mistake, which is the mistake that actually happens. */
    private const val TOLERANCE: Double = 0.10

    /** How long [samples] samples of [rate] Hz are. Integer maths: no floating drift in a duration. */
    fun durationMs(samples: Int, rate: Int): Long = if (rate <= 0 || samples <= 0) 0 else samples * 1000L / rate

    /**
     * True when the audio and the timestamps describe the same thing.
     *
     * The old code could not fail this check because it derived both numbers from the same assumption;
     * now that the rate comes from the device, a mismatch means the recorder, the VAD and the spool
     * disagree about time, and text built on top of it would be nonsense.
     */
    fun looksConsistent(samples: Int, rate: Int, declaredMs: Long): Boolean {
        if (rate <= 0 || declaredMs <= 0 || samples <= 0) return false
        val measured = durationMs(samples, rate)
        return abs(measured - declaredMs).toDouble() / declaredMs <= TOLERANCE
    }

    /**
     * Brings captured PCM to [WHISPER_RATE]. Identity when the device already gave 16 kHz.
     *
     * Integer ratios (48k→16k, 32k→16k, 8k→…) decimate by averaging the group, which is a crude but
     * real low-pass: it removes the harshness that plain sample-dropping folds back in. Anything else
     * (44.1k) falls back to linear interpolation. Both paths are verified by decoding real speech.
     */
    fun toWhisperRate(pcm: ShortArray, fromRate: Int): ShortArray {
        if (fromRate == WHISPER_RATE || pcm.isEmpty()) return pcm
        require(fromRate > 0) { "sample rate must be positive, got $fromRate" }
        return if (fromRate % WHISPER_RATE == 0) decimate(pcm, fromRate / WHISPER_RATE) else interpolate(pcm, fromRate)
    }

    private fun decimate(pcm: ShortArray, factor: Int): ShortArray {
        val outLen = pcm.size / factor
        if (outLen <= 0) return ShortArray(0)
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            var sum = 0
            val base = i * factor
            for (j in 0 until factor) sum += pcm[base + j]
            out[i] = (sum / factor).toShort()
        }
        return out
    }

    private fun interpolate(pcm: ShortArray, fromRate: Int): ShortArray {
        val outLen = (pcm.size.toLong() * WHISPER_RATE / fromRate).toInt().coerceAtLeast(1)
        val step = fromRate.toDouble() / WHISPER_RATE
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * step
            val i0 = pos.toInt().coerceAtMost(pcm.size - 1)
            val i1 = (i0 + 1).coerceAtMost(pcm.size - 1)
            val frac = pos - i0
            val v = pcm[i0] * (1.0 - frac) + pcm[i1] * frac
            out[i] = v.toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}

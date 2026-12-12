package app.karin.app.speech

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A voice print from the audio, taken in the seconds before that audio is deleted (D-096).
 *
 * **What this is, exactly.** 13 mel-cepstral coefficients (mean and spread), the median pitch and the loudness
 * — 28 numbers describing the *shape* of someone's spectrum. Two windows by the same person in the same room
 * land close together; a different person lands further away. That is a real, measurable signal, and it is
 * enough to say "this sounds like the voice you called Ali" and, more importantly, "this does not sound like
 * anyone I know".
 *
 * **What this is not.** A neural speaker embedder (ECAPA, TitaNet) would separate voices the way the better
 * prior art does; those models are 20 MB of weights this repository cannot fetch, and pretending a hand-rolled
 * MFCC statistic is the same thing would be the kind of lie this project keeps deleting. So the labels this
 * produces are *suggestions with a confidence*, always correctable by the owner, and every correction is
 * counted so the accuracy claim stays testable (KI-58).
 *
 * Pure Kotlin, no Android: the maths is unit-tested against tones and silence.
 */
object VoiceFeatures {

    /** 13 mean + 13 spread cepstra + pitch + loudness. */
    const val DIM = 28

    private const val FRAME = 512
    private const val HOP = 256
    private const val MEL_FILTERS = 26
    private const val CEPS = 13
    private const val LOW_HZ = 60.0
    private const val HIGH_HZ = 7600.0
    private const val MIN_VOICED_FRAMES = 4

    /**
     * The print, or null when there is not enough sound to describe (silence, a click, a single blip). A null is
     * the honest answer to "who was this?" for 200 ms of noise, and callers must treat it as "unknown".
     */
    fun of(pcm: ShortArray, sampleRate: Int = 16_000): FloatArray? {
        if (pcm.size < FRAME * 2 || sampleRate <= 0) return null
        // Pre-emphasis (0.97) boosts higher formants that carry speaker timbre and are attenuated at distance.
        val rawSamples = DoubleArray(pcm.size) { pcm[it] / 32_768.0 }
        val samples = DoubleArray(pcm.size) { i ->
            if (i == 0) rawSamples[0] else rawSamples[i] - 0.97 * rawSamples[i - 1]
        }
        val filters = melFilters(sampleRate)
        val bins = FRAME / 2 + 1

        val cepstra = ArrayList<DoubleArray>()
        val rmsList = ArrayList<Double>()
        val pitches = ArrayList<Double>()

        var start = 0
        while (start + FRAME <= samples.size) {
            val frame = DoubleArray(FRAME) { i -> samples[start + i] * hann(i) }
            val rms = sqrt(frame.sumOf { it * it } / FRAME)
            if (rms < 1e-4) {
                start += HOP
                continue
            }
            val power = powerSpectrum(frame)
            val mel = DoubleArray(MEL_FILTERS) { f ->
                var sum = 0.0
                for (b in 0 until bins) sum += filters[f][b] * power[b]
                ln(sum.coerceAtLeast(1e-12))
            }
            val cep = dct(mel)
            cepstra.add(DoubleArray(CEPS) { cep[it + 1] })   // c0 is loudness; it is kept separately
            rmsList.add(rms)
            pitchOf(frame, sampleRate)?.let { pitches.add(it) }
            start += HOP
        }

        if (cepstra.size < MIN_VOICED_FRAMES) return null

        val mean = DoubleArray(CEPS)
        for (cep in cepstra) for (i in 0 until CEPS) mean[i] += cep[i] / cepstra.size
        val spread = DoubleArray(CEPS)
        for (cep in cepstra) for (i in 0 until CEPS) spread[i] += (cep[i] - mean[i]).pow(2) / cepstra.size
        for (i in 0 until CEPS) spread[i] = sqrt(spread[i])

        val pitch = if (pitches.isEmpty()) 0.0 else pitches.sorted()[pitches.size / 2]
        // Dynamic-range stability (spread of log-RMS) replaces raw absolute loudness so the same
        // speaker 20 cm vs 3 m away produces a consistent embedding after far-field AGC.
        val logRms = rmsList.map { 20.0 * log10(it.coerceAtLeast(1e-6)) }
        val rmsMean = logRms.average()
        val rmsSpread = sqrt(logRms.sumOf { (it - rmsMean).pow(2) } / logRms.size).coerceIn(0.0, 20.0)

        val vector = FloatArray(DIM)
        for (i in 0 until CEPS) {
            vector[i] = mean[i].toFloat()
            vector[CEPS + i] = spread[i].toFloat()
        }
        // Keep pitch as a gentle auxiliary cue (centered in [0..0.5] rather than 1.0..3.0 dominating MFCCs).
        vector[2 * CEPS] = if (pitch > 0.0) ((pitch - 150.0) / 500.0).toFloat() else 0f
        vector[2 * CEPS + 1] = (rmsSpread / 40.0).toFloat()

        // Unit length, so cosine similarity is a dot product and no dimension can dominate by scale alone.
        val norm = sqrt(vector.sumOf { (it * it).toDouble() })
        if (norm <= 1e-9 || norm.isNaN()) return null
        for (i in vector.indices) vector[i] = (vector[i] / norm.toFloat())
        return vector
    }

    /** Cosine similarity of two prints; 0 when either is unusable. */
    fun similarity(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na <= 0.0 || nb <= 0.0) return 0.0
        return dot / (sqrt(na) * sqrt(nb))
    }

    /** The running mean of a profile, re-normalised — one more sample cannot change a voice into another. */
    fun merge(centroid: FloatArray, samples: Int, next: FloatArray): FloatArray {
        if (centroid.size != next.size) return next
        val n = samples.coerceAtLeast(0).toDouble()
        val out = FloatArray(centroid.size) { ((centroid[it] * n + next[it]) / (n + 1)).toFloat() }
        val norm = sqrt(out.sumOf { (it * it).toDouble() })
        if (norm > 1e-9) for (i in out.indices) out[i] = (out[i] / norm.toFloat())
        return out
    }

    // ── internals ────────────────────────────────────────────────────────────

    private fun hann(i: Int): Double = 0.5 - 0.5 * cos(2.0 * PI * i / (FRAME - 1))

    private fun powerSpectrum(frame: DoubleArray): DoubleArray {
        val re = frame.copyOf(FRAME)
        val im = DoubleArray(FRAME)
        fft(re, im)
        val bins = FRAME / 2 + 1
        return DoubleArray(bins) { re[it] * re[it] + im[it] * im[it] }
    }

    /** Iterative radix-2 Cooley–Tukey, in place. Length must be a power of two (it is, 512). */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wRe = cos(angle)
            val wIm = sin(angle)
            var i = 0
            while (i < n) {
                var curRe = 1.0
                var curIm = 0.0
                for (k in 0 until len / 2) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + len / 2] * curRe - im[i + k + len / 2] * curIm
                    val vIm = re[i + k + len / 2] * curIm + im[i + k + len / 2] * curRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)

    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    /** Triangular filters on the mel scale, built once per call — 26 × 257 doubles, cheap next to a decode. */
    private fun melFilters(sampleRate: Int): Array<DoubleArray> {
        val bins = FRAME / 2 + 1
        val high = minOf(HIGH_HZ, sampleRate / 2.0 - 100.0)
        val melLow = hzToMel(LOW_HZ)
        val melHigh = hzToMel(high)
        val points = DoubleArray(MEL_FILTERS + 2) { melLow + (melHigh - melLow) * it / (MEL_FILTERS + 1) }
        val hz = DoubleArray(points.size) { melToHz(points[it]) }
        return Array(MEL_FILTERS) { f ->
            DoubleArray(bins) { b ->
                val freq = b * sampleRate.toDouble() / FRAME
                when {
                    freq <= hz[f] || freq >= hz[f + 2] -> 0.0
                    freq <= hz[f + 1] -> (freq - hz[f]) / (hz[f + 1] - hz[f])
                    else -> (hz[f + 2] - freq) / (hz[f + 2] - hz[f + 1])
                }
            }
        }
    }

    /** DCT-II, orthonormal. */
    private fun dct(input: DoubleArray): DoubleArray {
        val n = input.size
        return DoubleArray(n) { k ->
            var sum = 0.0
            for (i in 0 until n) sum += input[i] * cos(PI * k * (2 * i + 1) / (2.0 * n))
            sum * (if (k == 0) sqrt(1.0 / n) else sqrt(2.0 / n))
        }
    }

    /**
     * Median-ish fundamental frequency by autocorrelation, or null for an unvoiced frame.
     *
     * Pitch is a weak speaker cue on purpose — it is included with a small weight (1/100 of a Hz per unit)
     * because a hoarse day must not rename anyone, while the cepstra carry the identity.
     */
    private fun pitchOf(frame: DoubleArray, sampleRate: Int): Double? {
        val minLag = (sampleRate / 400.0).toInt()          // 400 Hz
        val maxLag = (sampleRate / 70.0).toInt()           // 70 Hz
        if (maxLag >= frame.size) return null
        var energy = 0.0
        for (v in frame) energy += v * v
        if (energy <= 1e-6) return null
        var bestLag = 0
        var best = 0.0
        for (lag in minLag..maxLag) {
            var sum = 0.0
            for (i in 0 until frame.size - lag) sum += frame[i] * frame[i + lag]
            if (sum > best) {
                best = sum
                bestLag = lag
            }
        }
        if (bestLag == 0 || best / energy < 0.25) return null
        return sampleRate.toDouble() / bestLag
    }

    /** Exposed for tests: a print in a readable form. */
    fun describe(vector: FloatArray): String =
        vector.joinToString(",") { "%.3f".format(abs(it)) }
}

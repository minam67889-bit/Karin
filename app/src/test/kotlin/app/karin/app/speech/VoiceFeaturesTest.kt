package app.karin.app.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The voice print is the one piece of D-096 that can be checked without a phone, so it is checked here: the
 * maths must produce a unit-length vector for speech-like audio, refuse silence, and put two recordings of the
 * same tone closer together than two different ones.
 */
class VoiceFeaturesTest {

    private fun tone(hz: Double, ms: Int = 1_500, amplitude: Double = 0.3, noise: Double = 0.0): ShortArray {
        val n = 16_000 * ms / 1000
        val rnd = java.util.Random(7)
        return ShortArray(n) { i ->
            val v = amplitude * sin(2 * PI * hz * i / 16_000.0) + noise * (rnd.nextDouble() - 0.5)
            (v * 32_767).toInt().coerceIn(-32_768, 32_767).toShort()
        }
    }

    @Test
    fun `a tone produces a unit vector of the expected size`() {
        val vector = VoiceFeatures.of(tone(220.0))
        assertNotNull(vector)
        assertEquals(VoiceFeatures.DIM, vector!!.size)
        val norm = sqrt(vector.sumOf { (it * it).toDouble() })
        assertEquals(1.0, norm, 1e-4)
    }

    @Test
    fun `silence is not a voice`() {
        assertNull(VoiceFeatures.of(ShortArray(16_000)))
    }

    @Test
    fun `a fragment shorter than two frames is refused`() {
        assertNull(VoiceFeatures.of(ShortArray(300) { 1_000 }))
    }

    @Test
    fun `the same tone twice is nearly identical`() {
        val a = VoiceFeatures.of(tone(180.0))!!
        val b = VoiceFeatures.of(tone(180.0))!!
        assertTrue(VoiceFeatures.similarity(a, b) > 0.99)
    }

    @Test
    fun `different voices land apart`() {
        val low = VoiceFeatures.of(tone(120.0))!!
        val high = VoiceFeatures.of(tone(1_400.0))!!
        assertTrue(VoiceFeatures.similarity(low, high) < 0.9)
    }

    @Test
    fun `background noise does not destroy the print`() {
        // Relative, not absolute: the same voice in a noisy room must stay closer to itself than to a
        // different voice. A fixed cosine here would be a magic number with a test attached.
        val clean = VoiceFeatures.of(tone(200.0, amplitude = 0.3))!!
        val noisy = VoiceFeatures.of(tone(200.0, amplitude = 0.3, noise = 0.05))!!
        val other = VoiceFeatures.of(tone(1_200.0, amplitude = 0.3))!!
        assertTrue(VoiceFeatures.similarity(clean, noisy) > VoiceFeatures.similarity(clean, other))
    }

    @Test
    fun `merging keeps the profile on the unit sphere`() {
        val a = VoiceFeatures.of(tone(200.0))!!
        val b = VoiceFeatures.of(tone(240.0))!!
        val merged = VoiceFeatures.merge(a, samples = 1, next = b)
        assertEquals(VoiceFeatures.DIM, merged.size)
        assertEquals(1.0, sqrt(merged.sumOf { (it * it).toDouble() }), 1e-4)
    }

    @Test
    fun `an unusable comparison is zero, not a guess`() {
        assertEquals(0.0, VoiceFeatures.similarity(FloatArray(0), FloatArray(0)), 0.0)
        assertEquals(0.0, VoiceFeatures.similarity(FloatArray(VoiceFeatures.DIM), FloatArray(VoiceFeatures.DIM)), 0.0)
    }
}

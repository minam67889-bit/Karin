package app.karin.app.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * The rate bug that made a good model produce a different sentence (D-091) is arithmetic, so it can be
 * pinned without a device: 1 s of 48 kHz must become 1 s of 16 kHz, and a segment whose samples disagree
 * with its own timestamps must be reported rather than silently believed.
 */
class AudioRateTest {

    private fun tone(samples: Int, rate: Int, hz: Double): ShortArray =
        ShortArray(samples) { i -> (sin(2 * Math.PI * hz * i / rate) * 12_000).toInt().toShort() }

    @Test
    fun `48 kHz becomes 16 kHz with the same duration`() {
        val source = tone(48_000, 48_000, 440.0)          // exactly one second
        val converted = AudioRate.toWhisperRate(source, 48_000)
        assertEquals(16_000, converted.size)
        assertEquals(1_000L, AudioRate.durationMs(converted.size, AudioRate.WHISPER_RATE))
    }

    @Test
    fun `44_1 kHz goes through interpolation and keeps its length within a millisecond`() {
        val source = tone(44_100, 44_100, 440.0)
        val converted = AudioRate.toWhisperRate(source, 44_100)
        assertEquals(16_000, converted.size)
        assertTrue(converted.any { it != 0.toShort() })
    }

    @Test
    fun `16 kHz is returned untouched`() {
        val source = tone(16_000, 16_000, 440.0)
        assertTrue(source === AudioRate.toWhisperRate(source, 16_000))
    }

    @Test
    fun `a three times slow segment is inconsistent and an honest one is not`() {
        assertTrue(AudioRate.looksConsistent(samples = 16_000, rate = 16_000, declaredMs = 1_000))
        // 48 000 samples labelled as 1 s of 16 kHz audio is exactly the bug: three seconds of samples.
        assertFalse(AudioRate.looksConsistent(samples = 48_000, rate = 16_000, declaredMs = 1_000))
    }
}

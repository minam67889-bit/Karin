package app.karin.engine.speech

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The detector's contract, in wave form rather than in DC.
 *
 * These frames used to be constant-amplitude samples (a flat 6000), which is a DC offset, not audio. The
 * detector now high-passes at ~85 Hz to keep table rumble and hum out of the noise floor, and a DC signal is
 * exactly what that filter removes — so a test built on DC would either fail or demand the rumble back. A 200 Hz
 * tone is what a voice looks like to this code, and its period (80 samples) divides the 480-sample frame, so
 * consecutive frames stay phase-continuous.
 */
class EnergyVadTest {

    private fun frame(amplitude: Int): ShortArray {
        val period = 80 // 200 Hz at 16 kHz
        return ShortArray(480) { i -> (amplitude * sin(2.0 * PI * (i % period) / period)).toInt().toShort() }
    }

    @Test
    fun `speech surrounded by silence yields one start and one silence boundary`() {
        val vad = EnergyVad()
        var t = 0L
        val events = mutableListOf<VadEvent>()

        repeat(10) { events += vad.accept(frame(0), t).events; t += 30 }        // 300 ms quiet
        repeat(20) { events += vad.accept(frame(6000), t).events; t += 30 }     // 600 ms speech
        repeat(40) { events += vad.accept(frame(0), t).events; t += 30 }        // 1200 ms quiet

        val start = events.filterIsInstance<VadEvent.SpeechStart>().single()
        val end = events.filterIsInstance<VadEvent.SpeechEnd>().single()
        assertEquals(BoundaryReason.SILENCE, end.reason)
        // Onset needs two frames (far-field policy), so the start lands one frame after the first loud one.
        assertTrue(start.atMs >= 300 && start.atMs <= 360, "start should follow the leading silence, was ${start.atMs}")
        assertTrue(end.endMs - end.startMs >= 540, "segment lost speech: ${end.endMs - end.startMs} ms")
        // And it must not swallow the whole hangover: 600 ms of speech is not a 1.4 s segment.
        assertTrue(end.endMs - end.startMs <= 700, "hangover was charged to the segment: ${end.endMs - end.startMs} ms")
        assertTrue(end.peakDb > -30.0, "peak should reflect loud speech, was ${end.peakDb}")
    }

    @Test
    fun `an unbroken monologue is cut at the maximum length and continues`() {
        val vad = EnergyVad(maxSegmentMs = 300)
        var t = 0L
        val events = mutableListOf<VadEvent>()
        repeat(30) { events += vad.accept(frame(6000), t).events; t += 30 }

        val ends = events.filterIsInstance<VadEvent.SpeechEnd>()
        assertTrue(ends.isNotEmpty(), "expected a forced cut")
        assertTrue(ends.all { it.reason == BoundaryReason.MAX_LEN })
        assertEquals(2, ends.size, "900 ms at a 300 ms cap is two cuts")
        assertEquals(ends.size + 1, events.filterIsInstance<VadEvent.SpeechStart>().size,
            "recording resumes after every cut")
    }

    @Test
    fun `steady room noise never opens a segment`() {
        val vad = EnergyVad()
        var t = 0L
        val events = mutableListOf<VadEvent>()
        repeat(160) { events += vad.accept(frame(40), t).events; t += 30 }   // ~4.8 s of a quiet fan

        assertTrue(events.isEmpty(), "noise was mistaken for speech: $events")
        assertTrue(vad.noiseFloorDb > -64.0, "the floor should sit near the room, is ${vad.noiseFloorDb}")
        assertTrue(vad.noiseFloorDb < -58.0, "the floor should track the room downward, is ${vad.noiseFloorDb}")
    }

    @Test
    fun `a brief burst opens and closes within a few frames`() {
        val vad = EnergyVad()
        var t = 0L
        val events = mutableListOf<VadEvent>()
        repeat(5) { events += vad.accept(frame(0), t).events; t += 30 }
        repeat(2) { events += vad.accept(frame(9000), t).events; t += 30 }   // a door slam, two frames
        repeat(40) { events += vad.accept(frame(0), t).events; t += 30 }

        val end = events.filterIsInstance<VadEvent.SpeechEnd>().single()
        assertTrue(end.endMs - end.startMs < 600, "a 60 ms burst must stay short: ${end.endMs - end.startMs} ms")
    }

    @Test
    fun `a single click cannot become a long segment`() {
        val vad = EnergyVad()
        var t = 0L
        val events = mutableListOf<VadEvent>()
        repeat(5) { events += vad.accept(frame(0), t).events; t += 30 }
        events += vad.accept(frame(9000), t).events; t += 30
        repeat(30) { events += vad.accept(frame(0), t).events; t += 30 }

        // The high-pass rings for a frame or two after a loud transient, which is enough for the two-frame
        // onset check to fire. What matters is that the result is a click-sized segment, not seconds of speech.
        val ends = events.filterIsInstance<VadEvent.SpeechEnd>()
        assertTrue(ends.all { it.endMs - it.startMs < 200 }, "a click grew into ${ends.map { it.endMs - it.startMs }}: $events")
    }
}

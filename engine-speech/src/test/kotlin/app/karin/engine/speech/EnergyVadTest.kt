package app.karin.engine.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EnergyVadTest {

    private fun frame(amplitude: Int): ShortArray = ShortArray(480) { amplitude.toShort() }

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
        assertTrue(end.startMs >= 300, "start should follow the leading silence, was ${start.atMs}")
        assertTrue(end.endMs - end.startMs >= 600, "segment lost speech: ${end.endMs - end.startMs} ms")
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
        assertTrue(vad.noiseFloorDb > -62.0, "the floor should have adapted upward, is ${vad.noiseFloorDb}")
    }

    @Test
    fun `a single loud frame is reported, and the caller decides if it is too short`() {
        val vad = EnergyVad()
        var t = 0L
        val events = mutableListOf<VadEvent>()
        repeat(5) { events += vad.accept(frame(0), t).events; t += 30 }
        events += vad.accept(frame(9000), t).events; t += 30              // a door slam
        repeat(30) { events += vad.accept(frame(0), t).events; t += 30 }

        val end = events.filterIsInstance<VadEvent.SpeechEnd>().single()
        assertTrue(end.endMs - end.startMs < 600, "a 30 ms burst must stay short: ${end.endMs - end.startMs}")
    }
}

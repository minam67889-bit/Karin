package app.karin.app.speech

import app.karin.app.capture.SegmentRecord
import app.karin.app.capture.SegmentSpool

/**
 * Merges neighbouring short segments into one window before whisper sees them (D-082).
 *
 * Why: the recorder cuts on pause, so normal speech arrives as 0.6–2 s fragments. Whisper wants tens of
 * seconds of context; given one second it hallucinates — a real device turned «سلام» into «السلام» and
 * «hi» into «bye». The fix is not a bigger model, it is not feeding it crumbs.
 *
 * Rules:
 * * a window never ends shorter than `minWindowMs` while another segment is adjacent in time;
 * * a gap larger than `maxGapMs` starts a new window (two utterances, not one);
 * * a window never exceeds `maxWindowMs` (whisper decodes in 30 s chunks);
 * * segments with a different sample rate are never concatenated — that would pitch-shift speech.
 */
class SegmentCoalescer(private val spool: SegmentSpool) {

    data class Window(
        val ids: List<String>,
        val startMs: Long,
        val endMs: Long,
        val sampleRate: Int,
        val pcm: ShortArray,
    ) {
        val durationMs: Long get() = endMs - startMs
        val key: String get() = ids.firstOrNull() ?: "window"
    }

    fun windows(segments: List<SegmentRecord>, settings: TranscriptionSettings): List<Window> {
        if (segments.isEmpty()) return emptyList()
        val ordered = segments.sortedBy { it.startMs }
        val out = mutableListOf<Window>()
        var group = mutableListOf<SegmentRecord>()

        fun flush() {
            if (group.isEmpty()) return
            build(group)?.let { out += it }
            group = mutableListOf()
        }

        for (segment in ordered) {
            val last = group.lastOrNull()
            if (last == null) {
                group.add(segment)
                continue
            }
            val gap = segment.startMs - last.endMs
            val tooLong = (segment.endMs - group.first().startMs) > settings.maxWindowMs
            val differentRate = last.sampleRate != segment.sampleRate
            if (gap > settings.maxGapMs || tooLong || differentRate) {
                // A real silence (or a format change) ends the utterance: never glue across it, even
                // if the window is still short — short is better than a sentence with a hole in it.
                flush()
                group.add(segment)
                continue
            }
            group.add(segment)
            // Close as soon as the window is big enough for whisper to have context.
            if (groupDuration(group) >= settings.minWindowMs) flush()
        }
        flush()
        return out
    }

    private fun groupDuration(group: List<SegmentRecord>): Long =
        (group.last().endMs - group.first().startMs)

    /** Reads and concatenates the group's PCM. Returns null when no audio survived retention. */
    private fun build(group: List<SegmentRecord>): Window? {
        val rate = group.first().sampleRate
        val chunks = ArrayList<ShortArray>(group.size)
        var total = 0
        for (record in group) {
            val pcm = spool.readPcm(record) ?: continue
            if (record.sampleRate != rate) continue
            chunks += pcm
            total += pcm.size
        }
        if (total == 0) return null
        val merged = ShortArray(total)
        var at = 0
        for (chunk in chunks) {
            chunk.copyInto(merged, at)
            at += chunk.size
        }
        return Window(
            ids = group.map { it.id },
            startMs = group.first().startMs,
            endMs = group.last().endMs,
            sampleRate = rate,
            pcm = merged,
        )
    }
}

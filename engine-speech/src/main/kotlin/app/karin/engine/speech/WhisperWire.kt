package app.karin.engine.speech

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * What the native decoder hands back, parsed (D-098).
 *
 * The format is deliberately not JSON. On the phone the JSON path failed twice in a row with a parse error
 * pointing at a byte that was part of valid JSON, and a transcriber that cannot read its own output is worth
 * nothing no matter which layer was at fault. Line-and-tab has no escaping, no library and no version:
 *
 * ```
 * lang\ten
 * t0\tt1\tlogprob\tnspeech\ttext
 * ```
 *
 * Timestamps are centiseconds, exactly as whisper reports them. The reader also still accepts the old JSON
 * shape, because a build that cannot read a payload its own JNI produced yesterday is not an upgrade.
 */
object WhisperWire {

    /** The parsed result, before it becomes a [Transcript]. */
    data class Segment(
        val t0: Long,
        val t1: Long,
        val text: String,
        val logprob: Double?,
        val noSpeech: Double?,
    )

    data class Parsed(val language: String?, val segments: List<Segment>)

    fun parse(raw: String, sampleRate: Int): Transcript {
        val parsed = if (raw.trimStart().startsWith("{")) parseJson(raw) else parseLines(raw)
        return Transcript(
            segments = parsed.segments.mapIndexed { index, segment ->
                TranscriptSegment(
                    index = index,
                    range = TimeRange(startMs = segment.t0 * 10, endMs = segment.t1 * 10),
                    text = segment.text.trim(),
                    language = parsed.language,
                    confidence = segment.logprob?.let { kotlin.math.exp(it) },
                    logprob = segment.logprob,
                    noSpeechProb = segment.noSpeech,
                )
            }.filter { it.text.isNotEmpty() },
            language = parsed.language,
            modelId = "whisper@" + sampleRate + "Hz",
        )
    }

    /** The current format. A malformed line is skipped, never fatal: one bad record must not lose a window. */
    fun parseLines(raw: String): Parsed {
        var language: String? = null
        val segments = ArrayList<Segment>()
        for (line in raw.split('\n')) {
            if (line.isBlank()) continue
            if (language == null && line.startsWith("lang\t")) {
                language = line.substringAfter('\t').trim().takeIf { it.isNotBlank() && it != "?" }
                continue
            }
            val parts = line.split('\t', limit = 5)
            if (parts.size < 5) continue
            val t0 = parts[0].toLongOrNull() ?: continue
            val t1 = parts[1].toLongOrNull() ?: t0
            val text = parts[4].trim()
            if (text.isEmpty()) continue
            segments.add(
                Segment(
                    t0 = t0,
                    t1 = t1,
                    text = text,
                    logprob = parts[2].toDoubleOrNull(),
                    // "nan" or "inf" from a broken probability must read as "unknown", not as a number.
                    noSpeech = parts[3].toDoubleOrNull()?.takeIf { it.isFinite() },
                ),
            )
        }
        return Parsed(language, segments)
    }

    /** The previous format, kept so an old payload still opens. */
    fun parseJson(raw: String): Parsed {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return Parsed(null, emptyList())
        val language = root["lang"]?.jsonPrimitive?.content
        val segments = (root["segments"] as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val t0 = obj["t0"]?.jsonPrimitive?.longOrNull ?: 0L
            val t1 = obj["t1"]?.jsonPrimitive?.longOrNull ?: t0
            val text = obj["text"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            Segment(
                t0 = t0,
                t1 = t1,
                text = text,
                logprob = obj["logprob"]?.jsonPrimitive?.doubleOrNull,
                noSpeech = obj["nspeech"]?.jsonPrimitive?.doubleOrNull,
            )
        }
        return Parsed(language, segments)
    }
}

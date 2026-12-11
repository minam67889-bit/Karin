package app.karin.app.speech

/**
 * Removes the one shape of repetition that is never what the speaker meant (D-093).
 *
 * The owner said «how are you» once and the transcript said it six times. Two things cause that, and this
 * file fixes the second: whisper's own `condition_on_previous_text` (now off in the JNI) makes a decode
 * feed itself its own output, and overlapping windows can carry the same sentence twice. The fix here is
 * deliberately narrow:
 *
 * * **only adjacent, identical** sentences or phrases are removed — a repeat that is *not* adjacent is
 *   left alone, because it can be a real repetition («گفتم که، گفتم که»);
 * * a phrase has to be at least [MIN_PHRASE_WORDS] words and appear at the *end* of the text, where
 *   whisper's loops actually happen;
 * * emphasis («خیلی خیلی خوب», "very very good") is untouched;
 * * nothing is rewritten, no words are added, no grammar is "corrected".
 *
 * The text is not the model's output any more, so every removal is counted and reported: the Record tab
 * prints "N repeated sentence(s) removed" instead of quietly handing over different text.
 */
internal object TranscriptCleaner {

    /** Three words is the shortest unit where a repeat is unambiguous in both Persian and English. */
    private const val MIN_PHRASE_WORDS = 3

    /** The longest phrase we are willing to treat as a unit; longer repeats are handled as sentences. */
    private const val MAX_PHRASE_WORDS = 12

    data class Cleaned(val text: String, val removed: Int = 0)

    /** Arabic code points that Persian writes differently; harmless in English text. */
    private val letterFixes = mapOf(
        '\u064a' to '\u06cc',   // ي → ی
        '\u0643' to '\u06a9',   // ك → ک
        '\u0629' to '\u0647',   // ة → ه
        '\u0649' to '\u06cc',   // ى → ی
    )

    private val sentenceBreak = Regex("(?<=[.!?؟…])\\s+")
    private val spaces = Regex("[ \\t\\u00a0]+")

    fun normalize(text: String): String {
        val builder = StringBuilder(text.length)
        for (character in text) {
            val digits = when (character) {
                in '\u0660'..'\u0669' -> ('0' + (character - '\u0660'))
                in '\u06F0'..'\u06F9' -> ('0' + (character - '\u06F0'))
                else -> null
            }
            builder.append(digits ?: letterFixes[character] ?: character)
        }
        var out = spaces.replace(builder.toString(), " ").trim()
        // Punctuation never takes a space before it in either script.
        out = out.replace(Regex(" ([،؛:,.!?؟…»)])"), "$1")
        return out
    }

    /** Comparison key: case, spacing, punctuation and ZWNJ ignored, so near-identical loops still match. */
    private fun key(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }

    /** Drops consecutive segments whose text is identical — whisper's looping on one window. */
    fun dropSegmentRepeats(segments: List<String>): Pair<List<String>, Int> {
        val kept = mutableListOf<String>()
        var removed = 0
        for (segment in segments) {
            val trimmed = segment.trim()
            if (trimmed.isEmpty()) continue
            if (kept.isNotEmpty() && key(trimmed).isNotEmpty() && key(trimmed) == key(kept.last())) {
                removed++
                continue
            }
            kept += trimmed
        }
        return kept to removed
    }

    fun dropDuplicateSentences(text: String): Cleaned {
        val sentences = sentenceBreak.split(text).filter { it.isNotBlank() }
        if (sentences.size < 2) return Cleaned(text.trim())
        val kept = mutableListOf<String>()
        var removed = 0
        for (sentence in sentences) {
            val trimmed = sentence.trim()
            if (kept.isNotEmpty() && key(trimmed).isNotEmpty() && key(trimmed) == key(kept.last())) {
                removed++
                continue
            }
            kept += trimmed
        }
        return Cleaned(kept.joinToString(" "), removed)
    }

    /**
     * Collapses a phrase repeated at the very end of the text: "how are you how are you how are you"
     * becomes "how are you". Six copies need five passes, so it loops until nothing changes.
     */
    fun dropRepeatedTail(text: String): Cleaned {
        var words = text.split(" ").filter { it.isNotEmpty() }
        var removed = 0
        var changed = true
        while (changed) {
            changed = false
            if (words.size < 2 * MIN_PHRASE_WORDS) break
            val largest = minOf(words.size / 2, MAX_PHRASE_WORDS)
            for (size in largest downTo MIN_PHRASE_WORDS) {
                if (words.subList(words.size - size, words.size) ==
                    words.subList(words.size - 2 * size, words.size - size)
                ) {
                    words = words.subList(0, words.size - size).toList()
                    removed++
                    changed = true
                    break
                }
            }
        }
        return Cleaned(words.joinToString(" "), removed)
    }

    /** The whole chain: normalise, remove consecutive duplicate sentences, then collapse a repeated tail. */
    fun clean(text: String): Cleaned {
        if (text.isBlank()) return Cleaned("")
        var result = normalize(text)
        var removed = 0
        val sentences = dropDuplicateSentences(result)
        removed += sentences.removed
        result = sentences.text
        val tail = dropRepeatedTail(result)
        removed += tail.removed
        result = normalize(tail.text)
        return Cleaned(result, removed)
    }

    /**
     * Cleans one window: whisper's segments first (it repeats whole segments), then the joined text.
     * Returns the text and how many repeats were removed, so the caller can log and show the count.
     */
    fun cleanWindow(segmentTexts: List<String>): Pair<Cleaned, Int> {
        val (kept, droppedSegments) = dropSegmentRepeats(segmentTexts)
        val cleaned = clean(kept.joinToString(" "))
        return cleaned to droppedSegments
    }
}

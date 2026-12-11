package app.karin.app.speech

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * The transcripts. This is the record the memory layer will cite — the audio was only evidence and is
 * already deleted (D-067). `language` is the language whisper detected, or null when the segment mixed
 * two languages and no single tag was honest (D-062).
 */
/**
 * One of the other decodes of the same window (D-094). Kept only when more than one pass ran and the texts
 * were not identical: the owner asked to be able to choose when the passes disagree, and a choice needs the
 * other answers to exist somewhere after the screen is closed.
 */
@Serializable
data class TranscriptAlternative(
    /** Which pass produced it: `as-recorded`, `language-locked`, `level-normalised`. */
    val pass: String,
    val text: String,
    val score: Double,
    val language: String? = null,
)

@Serializable
data class TranscriptRecord(
    /** The first segment of the window; also the identity used by the semantic index. */
    val segmentId: String,
    /**
     * Every segment the window covered (D-082). One transcript can stand for several recordings after
     * coalescing, and deleting it must be able to say which audio it owns.
     */
    val segmentIds: List<String> = emptyList(),
    val text: String,
    val language: String? = null,
    val modelId: String,
    val startMs: Long,
    val endMs: Long,
    val createdAt: Long,
    /** Wall clock of [startMs] (D-091); 0 for transcripts written before the field existed. */
    val recordedAtEpochMs: Long = 0,
    /** True once the owner corrected the text by hand; a corrected record must be visibly corrected. */
    val edited: Boolean = false,
    /** The other decodes of the same audio, best first, excluding [text] itself (D-094). */
    val alternatives: List<TranscriptAlternative> = emptyList(),
    /** Why the passes were not trusted, in words; null when the first decode was convincing. */
    val uncertainty: String? = null,
    /**
     * Who was speaking, as the owner named them (D-096). Null is "not known" — never "someone", and never a
     * guess presented as a fact.
     */
    val speaker: String? = null,
    /** True when the app guessed [speaker] and the owner has not confirmed it yet. */
    val speakerAuto: Boolean = false,
    /** The similarity that produced the guess, kept so a wrong label can be traced to a number. */
    val speakerSimilarity: Double? = null,
    /**
     * The voice print of this window (28 numbers, see [VoiceFeatures]). Kept so renaming months later still
     * teaches the profile — the audio is long gone by then, and that is the point.
     */
    val voice: List<Float> = emptyList(),
)

class TranscriptStore(private val store: EncryptedJson) {
    private val name = "transcripts.json"
    private val serializer = ListSerializer(TranscriptRecord.serializer())

    fun list(): List<TranscriptRecord> = store.read(name, serializer, emptyList()).sortedByDescending { it.startMs }

    fun find(segmentId: String): TranscriptRecord? = list().firstOrNull { it.segmentId == segmentId }

    /** Names (or un-names) the speaker of one transcript; the text is untouched. */
    fun updateSpeaker(segmentId: String, speaker: String?, auto: Boolean, similarity: Double? = null): TranscriptRecord? {
        val record = find(segmentId) ?: return null
        val updated = record.copy(speaker = speaker, speakerAuto = auto, speakerSimilarity = similarity)
        save(updated)
        return updated
    }

    fun save(record: TranscriptRecord) {
        store.write(name, serializer, list().filterNot { it.segmentId == record.segmentId } + record)
    }

    /**
     * The owner's correction (D-094). `edited = true` is not decoration: it is the difference between text
     * the model produced and text a person vouched for, and every later reader — the chat, the memory
     * consolidator, the owner himself — is entitled to know which one it is looking at.
     */
    fun updateText(segmentId: String, newText: String): TranscriptRecord? {
        val current = find(segmentId) ?: return null
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || trimmed == current.text) return current
        val updated = current.copy(text = trimmed, edited = true)
        save(updated)
        return updated
    }

    /** Adopts one of the other passes as the text — still the owner's decision, so it counts as edited. */
    fun chooseAlternative(segmentId: String, pass: String): TranscriptRecord? {
        val current = find(segmentId) ?: return null
        val picked = current.alternatives.firstOrNull { it.pass == pass } ?: return current
        val updated = current.copy(
            text = picked.text,
            language = picked.language ?: current.language,
            edited = true,
            alternatives = current.alternatives.filterNot { it.pass == pass } + TranscriptAlternative(
                pass = "previous",
                text = current.text,
                score = 0.0,
                language = current.language,
            ),
        )
        save(updated)
        return updated
    }

    fun delete(segmentId: String) {
        store.write(name, serializer, list().filterNot { it.segmentId == segmentId })
    }

    fun totalCharacters(): Int = list().sumOf { it.text.length }
}

package app.karin.app.speech

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * The transcripts. This is the record the memory layer will cite — the audio was only evidence and is
 * already deleted (D-067). `language` is the language whisper detected, or null when the segment mixed
 * two languages and no single tag was honest (D-062).
 */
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
    val edited: Boolean = false,
)

class TranscriptStore(private val store: EncryptedJson) {
    private val name = "transcripts.json"
    private val serializer = ListSerializer(TranscriptRecord.serializer())

    fun list(): List<TranscriptRecord> = store.read(name, serializer, emptyList()).sortedByDescending { it.startMs }

    fun find(segmentId: String): TranscriptRecord? = list().firstOrNull { it.segmentId == segmentId }

    fun save(record: TranscriptRecord) {
        store.write(name, serializer, list().filterNot { it.segmentId == record.segmentId } + record)
    }

    fun delete(segmentId: String) {
        store.write(name, serializer, list().filterNot { it.segmentId == segmentId })
    }

    fun totalCharacters(): Int = list().sumOf { it.text.length }
}

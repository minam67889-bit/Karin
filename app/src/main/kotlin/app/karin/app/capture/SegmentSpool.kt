package app.karin.app.capture

import app.karin.app.store.EncryptedJson
import app.karin.crypto.BlobCipher
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * One finished speech segment. The PCM is encrypted under its own id, so a segment file moved out of
 * the audio directory (or renamed) fails to open — the associated data binds it to this record.
 */
@Serializable
data class SegmentRecord(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val reason: String,              // BoundaryReason name, recorded rather than re-derived
    val peakDb: Double,
    val sampleRate: Int,
    val bytes: Long,
    val createdAt: Double = 0.0,
    val transcribed: Boolean = false,
    val language: String? = null,    // per segment, null = mixed (D-062)
)

/**
 * Encrypted speech segments on disk. PCM only for as long as it is needed: [purge] is the retention
 * rule, and a segment disappears the moment its transcript exists (D-064).
 *
 * Why files and not a database: the ASR stage wants to read a whole segment as one buffer, and a
 * multi-megabyte blob in the JSON store would rewrite every other document on every write.
 */
class SegmentSpool(
    private val cipher: BlobCipher,
    private val dir: File,
    private val store: EncryptedJson,
) {
    private val serializer = ListSerializer(SegmentRecord.serializer())
    private val index = "segments.json"
    private val audioDir = File(dir, "pcm").apply { mkdirs() }

    fun list(): List<SegmentRecord> = store.read(index, serializer, emptyList()).sortedByDescending { it.startMs }

    fun save(
        pcm: ShortArray,
        startMs: Long,
        endMs: Long,
        reason: String,
        peakDb: Double,
        sampleRate: Int,
    ): SegmentRecord {
        val id = UUID.randomUUID().toString()
        val bytes = ByteArray(pcm.size * 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
        cipher.write(File(audioDir, "$id.pcm"), id.toByteArray(), bytes)

        val record = SegmentRecord(
            id = id,
            startMs = startMs,
            endMs = endMs,
            reason = reason,
            peakDb = peakDb,
            sampleRate = sampleRate,
            bytes = bytes.size.toLong(),
            createdAt = System.currentTimeMillis().toDouble(),
        )
        store.write(index, serializer, list() + record)
        return record
    }

    fun readPcm(record: SegmentRecord): ShortArray? = runCatching {
        val bytes = cipher.read(File(audioDir, "${record.id}.pcm"), record.id.toByteArray())
        val shorts = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        shorts
    }.getOrNull()

    /**
     * Marks a segment as transcribed and drops its audio in the same write: once the text exists the
     * PCM is evidence nobody needs, and keeping it would make "delete the audio" a lie (D-067).
     */
    fun markTranscribed(id: String, language: String?): Boolean {
        val all = list()
        val record = all.firstOrNull { it.id == id } ?: return false
        val updated = all.map { if (it.id == id) it.copy(transcribed = true, language = language) else it }
        store.write(index, serializer, updated)
        File(audioDir, "${record.id}.pcm").delete()
        return true
    }

    fun pendingTranscription(): List<SegmentRecord> = list().filter { !it.transcribed }

    /** Deletes the audio and the record together — a record without its PCM is a lie in the list. */
    fun delete(id: String) {
        File(audioDir, "$id.pcm").delete()
        store.write(index, serializer, list().filterNot { it.id == id })
    }

    /**
     * Retention. `keepMs` is a ceiling for *untranscribed* audio only: once a segment is transcribed
     * the PCM is deleted immediately (the transcript is the memory, the audio was the evidence).
     */
    fun purge(nowMs: Long, keepMs: Long): Int {
        var removed = 0
        for (record in list()) {
            val expired = nowMs - record.startMs > keepMs
            if (record.transcribed || expired) {
                File(audioDir, "${record.id}.pcm").delete()
                removed++
            }
        }
        if (removed > 0) {
            store.write(index, serializer, list().filterNot { it.transcribed || nowMs - it.startMs > keepMs })
        }
        return removed
    }

    fun totalBytes(): Long = audioDir.listFiles()?.sumOf { it.length() } ?: 0L

    fun speakMillis(): Long = list().sumOf { it.endMs - it.startMs }
}

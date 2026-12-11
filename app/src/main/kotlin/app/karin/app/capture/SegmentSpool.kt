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
    /**
     * Wall clock of [startMs] (D-091). [startMs] is milliseconds into the recording session — what the UI
     * shows — while retention and the transcript header need a date. Comparing a session offset with
     * `System.currentTimeMillis()` marked every segment as seven days old, so untranscribed audio was
     * deleted on the next start, and dates rendered as 1970.
     */
    val recordedAtEpochMs: Long = 0,
    val transcribed: Boolean = false,
    val language: String? = null,    // per segment, null = mixed (D-062)
    /**
     * The audio was deleted by retention before anything transcribed it. The record stays so the gap
     * is visible — a silent disappearance would look like the recorder never heard anything.
     */
    val audioExpired: Boolean = false,
    /**
     * How many transcription passes have tried and failed on this segment (D-089).
     *
     * Without it a segment that whisper cannot read is retried forever: every pass spends minutes on it,
     * the pending count never falls, and the owner sees "it never converts anything" without a reason.
     */
    val failedAttempts: Int = 0,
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
            recordedAtEpochMs = System.currentTimeMillis(),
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

    /**
     * Segments that still have audio and no text; expired and repeatedly-failed ones are excluded, so the
     * queue stops burning minutes on audio it cannot read (D-089).
     */
    fun pendingTranscription(): List<SegmentRecord> =
        list().filter { !it.transcribed && !it.audioExpired && it.failedAttempts < MAX_ATTEMPTS }

    /** Gives up on a segment after repeated failures, keeping the record so the gap stays visible. */
    fun markAttemptFailed(id: String) {
        val all = list()
        val record = all.firstOrNull { it.id == id } ?: return
        if (record.failedAttempts >= MAX_ATTEMPTS) return
        store.write(index, serializer, all.map { if (it.id == id) it.copy(failedAttempts = it.failedAttempts + 1) else it })
    }

    /** The audio file is gone or unreadable: park it immediately instead of retrying it forever. */
    fun markUnreadable(id: String) {
        val all = list()
        if (all.none { it.id == id }) return
        store.write(index, serializer, all.map { if (it.id == id) it.copy(failedAttempts = MAX_ATTEMPTS) else it })
    }

    /** The owner asks for another try: every failure counter goes back to zero. */
    fun retryFailed(): Int {
        val all = list()
        val stuck = all.count { it.failedAttempts > 0 && !it.transcribed }
        if (stuck == 0) return 0
        store.write(index, serializer, all.map { if (it.transcribed) it else it.copy(failedAttempts = 0) })
        return stuck
    }

    /** Segments the owner would have transcribed but which are now parked as unreadable. */
    fun parkedCount(): Int = list().count { !it.transcribed && !it.audioExpired && it.failedAttempts >= MAX_ATTEMPTS }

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
        val all = list()
        var removed = 0
        val kept = all.mapNotNull { record ->
            // Age from the wall clock. A record written before this field existed reports 0 and is
            // treated as fresh rather than expired: deleting the owner's audio on upgrade is worse than
            // keeping it one retention period too long.
            val ageMs = if (record.recordedAtEpochMs > 0) nowMs - record.recordedAtEpochMs else 0L
            val expired = ageMs > keepMs
            when {
                record.transcribed -> {
                    File(audioDir, "${record.id}.pcm").delete()
                    removed++
                    null                                   // the text is all that matters now
                }
                expired && !record.audioExpired -> {
                    File(audioDir, "${record.id}.pcm").delete()
                    removed++
                    record.copy(audioExpired = true)       // keep the gap, drop the bytes
                }
                else -> record
            }
        }
        if (removed > 0) store.write(index, serializer, kept)
        return removed
    }

    fun totalBytes(): Long = audioDir.listFiles()?.sumOf { it.length() } ?: 0L

    fun speakMillis(): Long = list().sumOf { it.endMs - it.startMs }

    companion object {
        /** Three strikes, then the segment is parked and the UI offers a retry (D-089). */
        const val MAX_ATTEMPTS = 3
    }
}

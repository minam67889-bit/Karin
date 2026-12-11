package app.karin.app.speech

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable

/**
 * The verdict of the last speech pass, kept across restarts (D-090).
 *
 * The owner asked for the thing every normal app has: after it finishes, you can still see that it
 * finished, when, and how it went. A `Progress` living only in memory forgot the moment the tab was
 * recreated, which is indistinguishable from "it never ran".
 */
@Serializable
data class TranscriptionRun(
    val atMs: Long,
    val durationMs: Long,
    val converted: Int,
    val failed: Int,
    val parked: Int,
    val stoppedByOwner: Boolean,
    val windows: Int,
    val model: String? = null,
    val error: String? = null,
)

class TranscriptionRunStore(private val store: EncryptedJson) {
    private val name = "transcription-last-run.json"

    fun last(): TranscriptionRun? = store.read(name, TranscriptionRun.serializer().nullable, null)

    fun save(run: TranscriptionRun) = store.write(name, TranscriptionRun.serializer(), run)
}

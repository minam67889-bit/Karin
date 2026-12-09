package app.karin.engine.speech

/**
 * Speech ports (docs/AUDIO_PIPELINE.md). Implementations bind to the sherpa-onnx AAR built from a
 * pinned tag; the interfaces exist now so the pipeline and its tests do not wait for the native
 * artefact.
 */
data class TimeRange(val startMs: Long, val endMs: Long)

data class TranscriptSegment(
    val index: Int,
    val range: TimeRange,
    val text: String,
    val language: String?,
    val confidence: Double?,
    val speakerAnon: Int? = null,
)

data class Transcript(val segments: List<TranscriptSegment>, val language: String?, val modelId: String)

interface VadEngine {
    /** Feed 30 ms of 16 kHz mono PCM; returns true when speech starts/ends on this frame. */
    fun feed(pcm: ShortArray): List<VadEvent>

    sealed class VadEvent {
        data class SpeechStart(val atMs: Long) : VadEvent()
        data class SpeechEnd(val atMs: Long) : VadEvent()
    }
}

interface AsrEngine {
    val modelId: String
    suspend fun transcribe(pcm: ShortArray, sampleRate: Int, language: String? = null): Result<Transcript>
}

interface Diarizer {
    /** Anonymous speaker indices only — identity association is a separate, consented step. */
    suspend fun diarize(pcm: ShortArray, sampleRate: Int, maxSpeakers: Int = 8): Result<List<Pair<TimeRange, Int>>>
}

/**
 * Placeholder that fails loudly instead of pretending. A silent "empty transcript" would look
 * like a successful run of silence and corrupt the memory pipeline's assumptions.
 */
class UnavailableAsrEngine(override val modelId: String = "unavailable") : AsrEngine {
    override suspend fun transcribe(pcm: ShortArray, sampleRate: Int, language: String?): Result<Transcript> =
        Result.failure(UnsupportedOperationException("sherpa-onnx AAR not built — see IMPLEMENTATION_LOG M6"))
}

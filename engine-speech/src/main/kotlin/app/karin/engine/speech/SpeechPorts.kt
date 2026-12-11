package app.karin.engine.speech

/**
 * Speech ports (docs/AUDIO_PIPELINE.md).
 *
 * [AsrEngine] is implemented by [WhisperAsrEngine] on whisper.cpp (pinned in scripts/fetch-native.sh);
 * the VAD is the hand-written [EnergyVad]. Diarization has no implementation yet, and its port says
 * so rather than returning a single anonymous speaker for everyone.
 */
data class TimeRange(val startMs: Long, val endMs: Long)

data class TranscriptSegment(
    val index: Int,
    val range: TimeRange,
    val text: String,
    val language: String?,
    val confidence: Double?,
    val speakerAnon: Int? = null,
    /**
     * Whisper's own average log-probability for this segment (D-094): near 0 means the model was sure,
     * -1.0 or worse means it was guessing. Null when the engine cannot report it (a remote engine that does
     * not send it), so "unknown" never looks like "bad".
     */
    val logprob: Double? = null,
    /**
     * Whisper's no-speech probability for the same segment. High values are how a hallucination over
     * silence announces itself; the pass chooser weights this heavily because a confident invention is
     * worse than an honest gap.
     */
    val noSpeechProb: Double? = null,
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
        Result.failure(UnsupportedOperationException("no ASR engine was constructed — see KNOWN_ISSUES KI-28/KI-29"))
}

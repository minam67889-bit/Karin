package app.karin.engine.speech

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File

/**
 * whisper.cpp behind the [AsrEngine] port (D-063).
 *
 * Multilingual by construction: the model is one of the `.bin` GGML whispers (`tiny`, `base`,
 * `small`, `large-v3-turbo`, quantized), never a `*.en` variant — an English-only model is useless for
 * a Persian conversation, and the `.en` files are indistinguishable from the rest at a glance.
 *
 * Language policy: `languageHint` comes from `Bilingual.languageHint`, which returns null for a mixed
 * utterance; null becomes whisper's `auto`, which detects per recording. That is the only honest
 * option, because the recording itself may switch languages mid-sentence.
 */
class WhisperAsrEngine(
    private val model: File,
    private val threads: Int = 4,
    /** Domain words improve recognition of names and jargon without retraining anything. */
    private val initialPrompt: String? = null,
) : AsrEngine {

    override val modelId: String = model.name

    private val handle: Long by lazy { WhisperNative.load(model.absolutePath) }

    val isAvailable: Boolean get() = WhisperNative.available && handle != 0L

    override suspend fun transcribe(pcm: ShortArray, sampleRate: Int, language: String?): Result<Transcript> =
        withContext(Dispatchers.Default) {
            if (!isAvailable) {
                return@withContext Result.failure(
                    IllegalStateException("whisper model not loaded: ${model.name}"),
                )
            }
            if (sampleRate != REQUIRED_RATE) {
                return@withContext Result.failure(
                    IllegalArgumentException("whisper needs $REQUIRED_RATE Hz mono, got $sampleRate"),
                )
            }
            if (pcm.size < REQUIRED_RATE / 4) {
                return@withContext Result.failure(IllegalArgumentException("clip shorter than 250 ms"))
            }
            val floats = FloatArray(pcm.size) { pcm[it] / 32_768.0f }
            val json = WhisperNative.transcribe(handle, floats, threads, language, initialPrompt)
                ?: return@withContext Result.failure(IllegalStateException("whisper_full failed"))
            val parsed = runCatching { parse(json, sampleRate) }.getOrElse { return@withContext Result.failure(it) }
            Result.success(parsed)
        }

    fun release() {
        if (handle != 0L) WhisperNative.free(handle)
    }

    private fun parse(json: String, sampleRate: Int): Transcript {
        val root = Json.parseToJsonElement(json).jsonObject
        val detected = root["lang"]?.jsonPrimitive?.content
        val segments = (root["segments"] as? JsonArray).orEmpty()
        val mapped = segments.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val t0 = obj["t0"]?.jsonPrimitive?.longOrNull ?: 0L
            val t1 = obj["t1"]?.jsonPrimitive?.longOrNull ?: t0
            val text = obj["text"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (text.isEmpty()) return@mapIndexedNotNull null
            // Confidence comes from the JNI (D-094): average token log-probability and the no-speech
            // probability. Without them, "which of three decodes is better" would be decided by length.
            val logprob = obj["logprob"]?.jsonPrimitive?.doubleOrNull
            val noSpeech = obj["nspeech"]?.jsonPrimitive?.doubleOrNull
            TranscriptSegment(
                index = index,
                // whisper reports centiseconds.
                range = TimeRange(startMs = t0 * 10, endMs = t1 * 10),
                text = text,
                language = detected,
                confidence = logprob?.let { kotlin.math.exp(it) },
                logprob = logprob,
                noSpeechProb = noSpeech,
            )
        }
        return Transcript(segments = mapped, language = detected, modelId = modelId + "@" + sampleRate + "Hz")
    }

    companion object {
        const val REQUIRED_RATE: Int = 16_000

        /** True when the native library and a model can be used at all. */
        fun supported(): Boolean = WhisperNative.available
    }
}

/**
 * The JNI surface. Bytes in, bytes out — the transcript comes back as UTF-8 JSON, because building
 * Java strings from C++ is where UTF-8 gets mangled (the same reason the TDLib bridge uses arrays).
 */
object WhisperNative {

    private val loaded: Boolean = runCatching { System.loadLibrary("karin_whisper") }.isSuccess

    val available: Boolean by lazy { loaded && runCatching { nativeIsReal() }.getOrDefault(false) }

    private external fun nativeIsReal(): Boolean
    private external fun nativeLoad(path: String): Long
    private external fun nativeFree(handle: Long)
    private external fun nativeTranscribe(
        handle: Long,
        samples: FloatArray,
        threads: Int,
        language: String?,
        initialPrompt: String?,
    ): ByteArray?

    internal fun load(path: String): Long = if (available) nativeLoad(path) else 0L
    internal fun free(handle: Long) { if (available) nativeFree(handle) }
    internal fun transcribe(
        handle: Long,
        samples: FloatArray,
        threads: Int,
        language: String?,
        initialPrompt: String?,
    ): String? {
        val bytes = nativeTranscribe(handle, samples, threads, language, initialPrompt) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }
}

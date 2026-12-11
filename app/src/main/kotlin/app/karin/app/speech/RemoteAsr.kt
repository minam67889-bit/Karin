package app.karin.app.speech

import app.karin.app.diagnostic.DiagnosticLog
import app.karin.engine.speech.AsrEngine
import app.karin.engine.speech.TimeRange
import app.karin.engine.speech.Transcript
import app.karin.engine.speech.TranscriptSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Speech on the owner's own server instead of whisper on the phone (D-092).
 *
 * Why this exists at all: on a Pura 70, whisper at four threads produced «چه خاما» for «چه خبر»,
 * decoded «Y» twice per sentence in the fast profile, and kept the phone warm while doing it. A single
 * 12-second window is not enough audio for a quantised model on two-to-four cores; nothing in this app
 * can fix that from the outside. A server-side `whisper-large-v3` in fp16, with noise reduction in
 * front of it, has the headroom to be accurate — and the phone only uploads a few hundred kilobytes
 * and waits.
 *
 * What is deliberately *not* in here:
 * * no model choice on the phone — the server decides, and reports what it used in the response header;
 * * no silent fallback — if the server does not answer, the window fails loudly and the audio stays on
 *   disk as pending (a fallback that quietly used whisper is how the owner ended up distrusting the
 *   text he was shown);
 * * no token in the log. Only host, bytes and duration.
 *
 * The endpoint is OpenAI-compatible (`POST /v1/audio/transcriptions`, multipart, bearer token) so the
 * server can be swapped for any implementation that speaks it — including a plain
 * `faster-whisper-server` container if the owner ever wants the simplest possible setup.
 */
@Serializable
data class RemoteSpeech(
    /** Off by default: a phone with no folder of settings must keep working exactly as before. */
    val enabled: Boolean = false,
    /** e.g. `http://3.138.187.37:8080` or `https://asr.example.com`. No trailing slash needed. */
    val url: String = "",
    /** Bearer token the server was started with. Stored encrypted like the rest of the settings. */
    val token: String = "",
    /** What the server should run; the gateway understands `whisper-large-v3` and its own aliases. */
    val model: String = "whisper-large-v3",
    /** Long windows on a busy CPU-only box can take a minute; a short timeout would fake failures. */
    val timeoutSec: Int = 180,
    /** Server-side noise reduction before recognition; the reason «چه خبر» survives a noisy room. */
    val denoise: Boolean = true,
) {
    val base: String get() = url.trim().trimEnd('/')

    /** Host only — this is the one thing the log is allowed to record. */
    val host: String get() = base.substringAfter("://").substringBefore('/').ifBlank { "?" }

    /** A URL the app can actually try: an empty one makes every window fail for a stupid reason. */
    val usable: Boolean get() = enabled && base.startsWith("http")

    /** Why this configuration cannot work, in words the tab can print; null when it is fine. */
    fun problem(): String? = when {
        !enabled -> "server transcription is off"
        base.isBlank() -> "no server address — paste one, e.g. http://1.2.3.4:8080"
        !base.startsWith("http") -> "the address must start with http:// or https://"
        token.isBlank() -> "no token — the server refuses requests without it"
        else -> null
    }
}

/** What the last server call did, so "is the server working?" is answered by a number, not a hope. */
data class RemoteHealth(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0,
    /** The model the server says it loaded, when it says. */
    val serverModel: String? = null,
    val atMs: Long = System.currentTimeMillis(),
)

/**
 * Uploads one window as a 16 kHz mono WAV and returns the transcript the server produced.
 *
 * The PCM never changes rate: [app.karin.app.capture.AudioRate] has already put it at
 * [app.karin.app.capture.AudioRate.WHISPER_RATE], which is what every ASR expects, and re-resampling
 * here would reintroduce exactly the bug D-091 fixed.
 */
class RemoteAsrEngine(private val config: RemoteSpeech) : AsrEngine {

    override val modelId: String = "server:${config.host}/${config.model}"

    override suspend fun transcribe(pcm: ShortArray, sampleRate: Int, language: String?): Result<Transcript> =
        withContext(Dispatchers.IO) {
            if (!config.usable) {
                return@withContext Result.failure(IllegalStateException(config.problem() ?: "server not configured"))
            }
            // Egress is decided in one place (ADR-0013); this is the only purpose that is switched on, and
            // it is on only because the owner typed the address himself.
            if (!app.karin.app.net.NetworkPolicy.isAllowed(app.karin.app.net.NetworkPolicy.Purpose.SPEECH_SERVER)) {
                return@withContext Result.failure(IllegalStateException("network egress for speech is disabled in this build"))
            }
            if (pcm.size < sampleRate / 4) {
                return@withContext Result.failure(IllegalArgumentException("clip shorter than 250 ms"))
            }
            val wav = wav16(pcm, sampleRate)
            val started = System.currentTimeMillis()
            runCatching {
                val response = post(wav, language)
                val elapsed = System.currentTimeMillis() - started
                DiagnosticLog.event(
                    "SPEECH", "server transcribed",
                    "host" to config.host, "bytes" to wav.size, "ms" to elapsed,
                    "chars" to response.text.length, "lang" to (response.language ?: "?"),
                )
                response
            }.fold(
                onSuccess = { response ->
                    if (response.text.isBlank()) {
                        Result.failure(IllegalStateException("the server returned no text for ${pcm.size / sampleRate} s of audio"))
                    } else {
                        val segments = if (response.segments.isEmpty()) {
                            listOf(
                                TranscriptSegment(
                                    index = 0,
                                    range = TimeRange(0, pcm.size * 1000L / sampleRate),
                                    text = response.text,
                                    language = response.language,
                                    confidence = null,
                                ),
                            )
                        } else response.segments
                        Result.success(Transcript(segments = segments, language = response.language, modelId = modelId))
                    }
                },
                onFailure = { cause ->
                    // The audio stays pending; the message is what the Record tab shows, so it must be
                    // specific enough to act on: wrong token, wrong port, server down, or a slow model.
                    DiagnosticLog.error(
                        "SPEECH", "server transcription failed", cause,
                        "host" to config.host, "ms" to (System.currentTimeMillis() - started),
                    )
                    Result.failure(IllegalStateException(cause.message ?: "server call failed", cause))
                },
            )
        }

    /** `GET /health` — the button that says whether the address, the token and the model are right. */
    suspend fun health(): RemoteHealth = withContext(Dispatchers.IO) {
        val problem = config.problem()
        if (problem != null) return@withContext RemoteHealth(ok = false, message = problem)
        val started = System.currentTimeMillis()
        try {
            val connection = open("/health", "GET")
            val code = connection.responseCode
            val body = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = body?.bufferedReader()?.use { it.readText() } ?: ""
            connection.disconnect()
            val elapsed = System.currentTimeMillis() - started
            val model = runCatching {
                Json.parseToJsonElement(text).jsonObject["model"]?.jsonPrimitive?.content
            }.getOrNull()
            // The server explains itself in `detail` (still loading, wrong token, busy). Printing that
            // sentence is the difference between "it does not work" and "it is loading, wait".
            val detail = runCatching {
                Json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.content
            }.getOrNull()
            val health = if (code in 200..299) {
                RemoteHealth(
                    ok = true,
                    message = "server answered in $elapsed ms" + (model?.let { " · model $it" } ?: ""),
                    latencyMs = elapsed,
                    serverModel = model,
                )
            } else {
                RemoteHealth(
                    ok = false,
                    message = detail?.takeIf { it.isNotBlank() } ?: describe(code, text),
                    latencyMs = elapsed,
                    atMs = System.currentTimeMillis(),
                )
            }
            DiagnosticLog.event(
                "SPEECH", "server health",
                "host" to config.host, "code" to code, "ms" to elapsed, "model" to (model ?: "?"),
            )
            health
        } catch (t: Throwable) {
            val elapsed = System.currentTimeMillis() - started
            DiagnosticLog.error("SPEECH", "server health failed", t, "host" to config.host, "ms" to elapsed)
            RemoteHealth(ok = false, message = transportMessage(t), latencyMs = elapsed)
        }
    }

    private data class Parsed(
        val text: String,
        val language: String?,
        val segments: List<TranscriptSegment>,
    )

    private fun post(wav: ByteArray, language: String?): Parsed {
        val boundary = "----karin" + System.nanoTime().toString(16)
        val body = buildMultipart(boundary, wav, language)
        val connection = open("/v1/audio/transcriptions", "POST")
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use { it.write(body) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        connection.disconnect()
        if (code !in 200..299) throw IOException(describe(code, text))
        return parse(text)
    }

    private fun buildMultipart(boundary: String, wav: ByteArray, language: String?): ByteArray {
        val out = ByteArrayOutputStream(wav.size + 1024)
        fun field(name: String, value: String) {
            out.write("--$boundary\r\n".toByteArray())
            out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
            out.write(value.toByteArray())
            out.write("\r\n".toByteArray())
        }
        field("model", config.model)
        field("response_format", "verbose_json")
        field("denoise", if (config.denoise) "true" else "false")
        if (!language.isNullOrBlank() && language != "auto") field("language", language)
        out.write("--$boundary\r\n".toByteArray())
        out.write("Content-Disposition: form-data; name=\"file\"; filename=\"window.wav\"\r\n".toByteArray())
        out.write("Content-Type: audio/wav\r\n\r\n".toByteArray())
        out.write(wav)
        out.write("\r\n--$boundary--\r\n".toByteArray())
        return out.toByteArray()
    }

    private fun open(path: String, method: String): HttpURLConnection {
        val connection = (URL(config.base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = config.timeoutSec * 1000
            setRequestProperty("Authorization", "Bearer ${config.token}")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Karin-Android")
        }
        return connection
    }

    /**
     * The server speaks OpenAI's shape. `text` is the contract; the segments are used when present so a
     * long window keeps its timestamps, and a server that only returns `text` still works.
     */
    private fun parse(json: String): Parsed {
        val root = Json.parseToJsonElement(json).jsonObject
        val text = root["text"]?.jsonPrimitive?.content?.trim().orEmpty()
        val language = root["language"]?.jsonPrimitive?.content
        val segments = (root["segments"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapIndexedNotNull { index, element ->
            val obj = element.jsonObject
            val line = obj["text"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (line.isEmpty()) return@mapIndexedNotNull null
            val start = (obj["start"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) * 1000
            val end = (obj["end"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) * 1000
            TranscriptSegment(
                index = index,
                range = TimeRange(start.toLong(), end.toLong()),
                text = line,
                language = language,
                confidence = null,
            )
        }
        // Some servers return only the segments; the joined text is then the answer.
        val effective = text.ifBlank { segments.joinToString(" ") { it.text } }
        return Parsed(text = effective, language = language, segments = segments)
    }

    private fun describe(code: Int, body: String): String {
        val detail = body.trim().take(160).replace(Regex("\\s+"), " ")
        return when {
            code == 401 || code == 403 -> "the server rejected the token (HTTP $code)"
            code == 404 -> "the server has no /v1/audio/transcriptions (HTTP 404) — is this the right port and path?"
            code == 413 -> "the audio was too large for the server (HTTP 413)"
            code in 500..599 -> "the server failed while transcribing (HTTP $code)${prefixed(detail)}"
            else -> "the server answered HTTP $code${prefixed(detail)}"
        }
    }

    private fun prefixed(detail: String): String = if (detail.isBlank()) "" else ": $detail"

    private fun transportMessage(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> "the server did not answer in time — try a longer window timeout"
        is java.net.UnknownHostException -> "the server address does not resolve"
        is java.net.ConnectException -> "nothing is listening at ${config.host} — is the service running and the port open?"
        else -> t.message ?: t::class.simpleName ?: "network error"
    }

    companion object {
        /** 44-byte RIFF header + little-endian PCM. Written by hand: no audio library on the phone. */
        fun wav16(pcm: ShortArray, sampleRate: Int): ByteArray {
            val dataBytes = pcm.size * 2
            val out = ByteArrayOutputStream(dataBytes + 44)
            fun le32(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
                out.write((value shr 16) and 0xFF)
                out.write((value shr 24) and 0xFF)
            }
            fun le16(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
            }
            out.write("RIFF".toByteArray())
            le32(36 + dataBytes)
            out.write("WAVEfmt ".toByteArray())
            le32(16)           // PCM chunk size
            le16(1)            // PCM
            le16(1)            // mono
            le32(sampleRate)
            le32(sampleRate * 2)  // byte rate
            le16(2)            // block align
            le16(16)           // bits per sample
            out.write("data".toByteArray())
            le32(dataBytes)
            for (sample in pcm) {
                le16(sample.toInt())
            }
            return out.toByteArray()
        }
    }
}

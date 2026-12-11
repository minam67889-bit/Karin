package app.karin.app.chat

import app.karin.app.diagnostic.DiagnosticLog
import app.karin.app.store.EncryptedJson
import app.karin.domain.port.EngineMode
import app.karin.domain.port.FinishReason
import app.karin.domain.port.LlmEngine
import app.karin.domain.port.LoadParams
import app.karin.domain.port.ModelDescriptor
import app.karin.domain.port.PromptRequest
import app.karin.domain.port.Token
import app.karin.domain.port.VerifyResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The main model, answering from somewhere else (D-093).
 *
 * Why: the phone's 4-bit model is the reason answers are short, slow and sometimes wrong, and the owner
 * already runs a Cloudflare Worker that fronts `llama-3.3-70b` — a model this phone cannot hold. The
 * worker speaks a Karin-native shape (`system`, context `blocks`, `history`, `user`), which is exactly
 * [PromptRequest], so the app can hand it the same question it would have given the local engine and get
 * a better answer without changing anything about how context is assembled.
 *
 * What is deliberately here:
 * * **the key is a setting, never a default** — this repository is public, and a committed key is a
 *   published key;
 * * **the same [buildRequest] path as local** — switching engines must not change what the model is told;
 * * **no silent fallback to the phone** — if the cloud fails, the chat says so and keeps the question,
 *   because an answer from a different, worse model would look like the same answer;
 * * **the request is cancellable** — a stop button that leaves the phone waiting on a socket is not a stop.
 */
@Serializable
data class CloudChat(
    val enabled: Boolean = false,
    /** Base URL, e.g. `https://karin-ai.heminacearbi.workers.dev` (no trailing slash needed). */
    val url: String = "",
    /** Bearer token. Stored encrypted with everything else; never logged, never defaulted. */
    val key: String = "",
    /** `karin-chat` (70B), `karin-fast` (8B), `karin-deep` (scout). The worker resolves aliases. */
    val model: String = "karin-chat",
    /** Stream tokens as they arrive: the difference between reading an answer and waiting for one. */
    val stream: Boolean = true,
    /** Optional sampling controls; null means "let the server decide". */
    val temperature: Double? = null,
    val maxTokens: Int = 700,
    val timeoutSec: Int = 150,
) {
    val base: String get() = url.trim().trimEnd('/')

    /** Host only — the one thing the diagnostic log may record. */
    val host: String get() = base.substringAfter("://").substringBefore('/').ifBlank { "?" }

    val usable: Boolean get() = enabled && base.startsWith("http") && key.isNotBlank()

    /** Why this cannot work, in a sentence the tab can print; null when it is fine. */
    fun problem(): String? = when {
        !enabled -> "cloud chat is off"
        base.isBlank() -> "no address — paste the worker URL"
        !base.startsWith("http") -> "the address must start with https:// (or http:// for a local test)"
        key.isBlank() -> "no API key"
        else -> null
    }

    companion object {
        /** The endpoint the worker exposes for this app; the OpenAI-shaped route is not needed. */
        const val CHAT_PATH: String = "/karin/v1/chat"
        const val HEALTH_PATH: String = "/karin/health"
    }
}

class CloudChatStore(private val store: EncryptedJson) {
    private val name = "cloud-chat.json"

    fun get(): CloudChat = store.read(name, CloudChat.serializer(), CloudChat())

    fun set(value: CloudChat) = store.write(name, CloudChat.serializer(), value)

    fun update(block: (CloudChat) -> CloudChat) = set(block(get()))
}

/** What the "Test cloud" button found, so "is it working?" is answered by a number. */
data class CloudHealth(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0,
    val defaultModel: String? = null,
    val models: List<String> = emptyList(),
)

class CloudLlmEngine(private val settings: () -> CloudChat) : LlmEngine {

    override fun installed(): List<ModelDescriptor> = emptyList()

    override suspend fun verify(descriptor: ModelDescriptor): VerifyResult = VerifyResult.Ok

    /** Nothing to load: the model is already awake on the other side of the network. */
    override suspend fun load(descriptor: ModelDescriptor, params: LoadParams): Result<Unit> = Result.success(Unit)

    override suspend fun countTokens(text: String): Int = (text.length / 4).coerceAtLeast(1)

    override suspend fun unload() = Unit

    override fun stream(request: PromptRequest, mode: EngineMode): Flow<Token> = channelFlow {
        // channelFlow, not flow: the socket is read on Dispatchers.IO while tokens have to reach the UI
        // immediately. `flow` forbids emitting from another context (an exception at runtime, not a
        // compile error), and a chat that dies the moment it starts streaming is worse than no chat.
        val config = settings()
        val problem = config.problem()
        if (problem != null) throw IllegalStateException(problem)
        val body = buildBody(config, request)
        val started = System.currentTimeMillis()
        if (config.stream) {
            var chars = 0
            var chunks = 0
            withContext(Dispatchers.IO) {
                val connection = open(config, CloudChat.CHAT_PATH)
                try {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toByteArray()) }
                    val code = connection.responseCode
                    val reader = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader() ?: throw IOException("the server sent no body (HTTP $code)")
                    if (code !in 200..299) {
                        val detail = reader.use { it.readText() }
                        throw IllegalStateException(describe(code, detail))
                    }
                    reader.use { handle ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val line = handle.readLine() ?: break
                            val trimmed = line.trim()
                            if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                            val payload = trimmed.removePrefix("data:").trim()
                            if (payload.isEmpty()) continue
                            if (payload == "[DONE]") break
                            val piece = deltaOf(payload)
                            if (piece.isNotEmpty()) {
                                chars += piece.length
                                chunks++
                                send(Token.Text(piece))
                            }
                        }
                    }
                } finally {
                    runCatching { connection.disconnect() }
                }
            }
            val elapsed = System.currentTimeMillis() - started
            DiagnosticLog.event(
                "CHAT", "cloud stream finished",
                "host" to config.host, "model" to config.model,
                "chunks" to chunks, "chars" to chars, "ms" to elapsed,
            )
            // The worker does not report token usage on the stream; reporting a guess as tok/s would be a
            // number the owner could act on and be wrong about, so it is left at zero.
            send(Token.Finished(FinishReason.STOP, 0, 0))
        } else {
            val text = withContext(Dispatchers.IO) { complete(config, body) }
            val elapsed = System.currentTimeMillis() - started
            DiagnosticLog.event(
                "CHAT", "cloud answer finished",
                "host" to config.host, "model" to config.model, "chars" to text.length, "ms" to elapsed,
            )
            send(Token.Text(text))
            send(Token.Finished(FinishReason.STOP, 0, 0))
        }
    }

    /** `GET /karin/health` — the app's proof that the address, the key and the models are right. */
    suspend fun health(): CloudHealth = withContext(Dispatchers.IO) {
        val config = settings()
        val problem = config.problem()
        if (problem != null) return@withContext CloudHealth(ok = false, message = problem)
        val started = System.currentTimeMillis()
        try {
            val connection = open(config, CloudChat.HEALTH_PATH)
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            connection.disconnect()
            val elapsed = System.currentTimeMillis() - started
            if (code !in 200..299) {
                return@withContext CloudHealth(ok = false, message = describe(code, body), latencyMs = elapsed)
            }
            val root = Json.parseToJsonElement(body).jsonObject
            val default = (root["default_model"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val models = (root["models"] as? JsonArray).orEmpty().mapNotNull {
                ((it as? JsonObject)?.get("id") as? kotlinx.serialization.json.JsonPrimitive)?.content
            }
            DiagnosticLog.event(
                "CHAT", "cloud health",
                "host" to config.host, "code" to code, "ms" to elapsed, "models" to models.size,
            )
            CloudHealth(
                ok = true,
                message = "cloud ok in $elapsed ms · default ${default ?: "?"} · ${models.size} model(s)",
                latencyMs = elapsed,
                defaultModel = default,
                models = models,
            )
        } catch (t: Throwable) {
            DiagnosticLog.error("CHAT", "cloud health failed", t, "host" to config.host)
            CloudHealth(ok = false, message = transport(t), latencyMs = System.currentTimeMillis() - started)
        }
    }

    // ── wire format ──────────────────────────────────────────────────────────

    private fun buildBody(config: CloudChat, request: PromptRequest): String {
        val json = buildJsonObject {
            put("model", config.model)
            put("system", request.system)
            if (request.blocks.isNotEmpty()) {
                put(
                    "blocks",
                    buildJsonArray {
                        request.blocks.forEach { block ->
                            add(
                                buildJsonObject {
                                    put("label", block.sourceLabel)
                                    put("text", block.text)
                                },
                            )
                        }
                    },
                )
            }
            if (request.history.isNotEmpty()) {
                put(
                    "history",
                    buildJsonArray {
                        request.history.forEach { turn ->
                            add(
                                buildJsonObject {
                                    put("role", if (turn.role == app.karin.domain.port.Turn.Role.USER) "user" else "assistant")
                                    put("text", turn.text)
                                },
                            )
                        }
                    },
                )
            }
            put("user", request.user)
            put("max_tokens", config.maxTokens.coerceAtLeast(64))
            put("stream", config.stream)
            config.temperature?.let { put("temperature", it) }
        }
        return json.toString()
    }

    private fun open(config: CloudChat, path: String): HttpURLConnection =
        (URL(config.base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = if (path == CloudChat.HEALTH_PATH) "GET" else "POST"
            connectTimeout = 15_000
            readTimeout = config.timeoutSec * 1000
            setRequestProperty("Authorization", "Bearer ${config.key}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", if (path == CloudChat.HEALTH_PATH) "application/json" else "text/event-stream")
            setRequestProperty("User-Agent", "Karin-Android")
        }

    private fun complete(config: CloudChat, body: String): String {
        val connection = open(config, CloudChat.CHAT_PATH)
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toByteArray()) }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        if (code !in 200..299) throw IllegalStateException(describe(code, text))
        val root = Json.parseToJsonElement(text).jsonObject
        (root["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.let { return it }
        val first = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val message = first?.get("message") as? JsonObject
        return (message?.get("content") as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
    }

    /** One SSE chunk → the text it carries. The worker normalises to OpenAI's shape. */
    private fun deltaOf(payload: String): String {
        val root = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return ""
        val first = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val delta = first?.get("delta") as? JsonObject
        (delta?.get("content") as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { return it }
        return (root["response"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
    }

    private fun describe(code: Int, body: String): String {
        val detail = runCatching {
            Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
        }.getOrNull()
            ?: body.trim().take(160).replace(Regex("\\s+"), " ")
        return when {
            code == 401 || code == 403 -> "the cloud model rejected the API key (HTTP $code)"
            code == 404 -> "the worker has no ${CloudChat.CHAT_PATH} (HTTP 404) — wrong address?"
            code == 413 -> "the request was too large for the worker (HTTP 413)"
            code == 429 -> "the cloud model is rate-limited (HTTP 429) — try again in a minute"
            code in 500..599 -> "the cloud failed (HTTP $code): $detail"
            else -> "the cloud answered HTTP $code: $detail"
        }
    }

    private fun transport(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> "the cloud did not answer in time"
        is java.net.UnknownHostException -> "the address does not resolve — check the worker URL"
        is java.net.ConnectException -> "nothing answered at host — is the worker deployed?"
        else -> t.message ?: t::class.simpleName ?: "network error"
    }
}

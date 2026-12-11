package app.karin.app.chat

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
import app.karin.app.model.ModelEntry
import app.karin.common.Ulid
import app.karin.domain.port.FinishReason
import app.karin.domain.port.Token
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chat state machine. Deliberately a plain object with Compose state instead of a ViewModel: the
 * session (and therefore this controller) is created by the unlock step, so it already has the
 * lifetime a ViewModel would give us, without a factory indirection.
 */
class ChatController(
    private val session: AppSession,
    private val scope: CoroutineScope,
) {
    /** Only chat models here; whisper files live in the same directory but are not promptable. */
    var models by mutableStateOf(session.models.byKind(app.karin.app.model.ModelKind.LLM)); private set

    // ── the cloud model (D-093) ──────────────────────────────────────────────
    /** What the owner typed; Compose state so a refresh cannot overwrite a half-typed key. */
    var cloudUrl by mutableStateOf(session.cloudChat.get().url)
        private set
    var cloudKey by mutableStateOf(session.cloudChat.get().key)
        private set
    var cloudModel by mutableStateOf(session.cloudChat.get().model)
        private set

    /** What "Test cloud" said, in words. Null until it has been pressed once. */
    var cloudStatus by mutableStateOf<String?>(null)
        private set

    /** True when answers come from the server instead of the phone. */
    val usingCloud: Boolean get() = session.cloudChat.get().usable

    /** Labels of the records the last answer was built from (D-073). Empty means unsourced. */
    var sources by mutableStateOf<List<String>>(emptyList()); private set
    var conversations by mutableStateOf(session.chats.list()); private set
    var current by mutableStateOf<Conversation?>(null); private set
    var streamingText by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var status by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var loadedModelId by mutableStateOf<String?>(null); private set
    var importProgress by mutableStateOf<Float?>(null)
        private set

    /**
     * The input field's text.
     *
     * Held on the controller rather than in a `remember` because another tab can pre-fill a question — "ask
     * about this Telegram message" must arrive in the chat tab already written (D-095).
     */
    var draft by mutableStateOf("")
        private set

    fun onDraft(value: String) { draft = value }

    private var job: Job? = null

    val selectedModel get() = models.firstOrNull { it.id == current?.modelId } ?: models.firstOrNull()

    fun refresh() {
        models = session.models.byKind(app.karin.app.model.ModelKind.LLM)
        conversations = session.chats.list()
    }

    fun open(conversation: Conversation?) { current = conversation; error = null; streamingText = "" }

    fun newConversation() {
        val now = System.currentTimeMillis()
        val conversation = Conversation(
            id = Ulid.at(now),
            title = "New chat",
            modelId = selectedModel?.id,
            template = selectedModel?.template ?: "CHATML",
            createdAt = now,
            updatedAt = now,
        )
        session.chats.save(conversation)
        refresh()
        open(conversation)
    }

    fun delete(conversation: Conversation) {
        session.chats.delete(conversation.id)
        if (current?.id == conversation.id) current = null
        refresh()
    }

    fun selectModel(modelId: String) {
        val entry = models.firstOrNull { it.id == modelId } ?: return
        current = (current ?: return).copy(modelId = entry.id, template = entry.template)
        current?.let { session.chats.save(it) }
        refresh()
    }

    fun importModel(uri: Uri, name: String?) = scope.launch {
        error = null; importProgress = 0f
        val result = withContext(Dispatchers.IO) {
            session.models.import(uri, name) { copied, total ->
                if (total > 0) importProgress = copied.toFloat() / total
            }
        }
        importProgress = null
        result.fold(
            onSuccess = { refresh(); current = current?.copy(modelId = it.id, template = it.template) },
            onFailure = {
                app.karin.app.diagnostic.DiagnosticLog.error("CHAT", "model import failed", it)
                error = "import failed: ${it.message}"
            },
        )
    }

    /** Used by the Telegram tab: a written question, plus context the owner pointed at. */
    fun askNow(question: String, pinned: List<ContextHit> = emptyList()) {
        draft = question
        send(question, pinned)
    }

    fun send(text: String, pinned: List<ContextHit> = emptyList()) {
        val cloud = session.cloudChat.get()
        val useCloud = cloud.usable
        // The local model is only required when the local model is the one answering (D-093).
        val entry: ModelEntry? = if (useCloud) null else selectedModel
        if (!useCloud) {
            val local = entry ?: run {
                error = "Import a .gguf model first — or point Karin at a cloud model above."
                return
            }
            // Refuse anything that is not a chat model by name *and* by kind (D-092). llama.cpp aborts on an
            // embedding GGUF instead of returning an error, and an abort closes the app with no message.
            if (local.modelKind != app.karin.app.model.ModelKind.LLM) {
                error = "${local.fileName} is a ${local.kind.lowercase()} file, not a chat model — open Models and change its kind"
                return
            }
        }
        val conversation = current ?: run { newConversation(); current } ?: return
        if (text.isBlank() || busy) return

        val userMessage = StoredMessage(
            id = Ulid.at(System.currentTimeMillis()), role = "user", text = text.trim(),
            atMs = System.currentTimeMillis(),
        )
        var updated = conversation.copy(
            messages = conversation.messages + userMessage,
            title = if (conversation.messages.isEmpty()) text.trim().take(40) else conversation.title,
            updatedAt = System.currentTimeMillis(),
        )
        session.chats.save(updated); current = updated; refresh()
        draft = ""

        busy = true; error = null
        status = if (useCloud) "asking ${cloud.model}…" else "loading model…"
        streamingText = ""
        job = scope.launch {
            // Reported inside the coroutine because retrieval is suspend once an embedding model is
            // involved (D-077); the list is exactly what the engine is about to be given.
            sources = runCatching {
                pinned.map { it.sourceLabel } + session.retriever.retrieve(text, limit = 6).map { it.sourceLabel }
            }.getOrDefault(pinned.map { it.sourceLabel }).distinct()
            if (useCloud) {
                loadedModelId = "cloud:${cloud.model}"
                status = "streaming from ${cloud.model}…"
            } else {
                val local = entry ?: return@launch
                val load = session.chatEngine.ensureLoaded(local)
                if (load.isFailure) {
                    busy = false; status = null
                    app.karin.app.diagnostic.DiagnosticLog.error(
                        "CHAT", "chat model failed to load", load.exceptionOrNull(), "model" to local.fileName,
                    )
                    error = "engine: ${load.exceptionOrNull()?.message}"
                    return@launch
                }
                loadedModelId = local.id
                status = null
            }
            val started = System.currentTimeMillis()
            var completionTokens = 0
            val buffer = StringBuilder()

            try {
                val history = updated.copy(messages = updated.messages.dropLast(1))
                val stream = if (useCloud) {
                    session.chatEngine.streamCloud(
                        history, text.trim(), session.cards.coreCards(), pinned = pinned,
                    )
                } else {
                    session.chatEngine.stream(
                        requireNotNull(entry), history, text.trim(), session.cards.coreCards(), pinned = pinned,
                    )
                }
                stream
                    .collect { token ->
                        when (token) {
                            is Token.Text -> {
                                buffer.append(token.value)
                                streamingText = buffer.toString()
                            }
                            is Token.Finished -> {
                                completionTokens = token.completionTokens
                                val seconds = (System.currentTimeMillis() - started).coerceAtLeast(1) / 1000.0
                                val tps = if (completionTokens > 0) completionTokens / seconds else 0.0
                                val assistant = StoredMessage(
                                    id = Ulid.at(System.currentTimeMillis()), role = "assistant",
                                    text = buffer.toString().trim(), atMs = System.currentTimeMillis(),
                                    completionTokens = completionTokens,
                                    tokensPerSecond = (tps * 10).toInt() / 10.0,
                                )
                                updated = updated.copy(
                                    messages = updated.messages + assistant,
                                    updatedAt = System.currentTimeMillis(),
                                )
                                session.chats.save(updated)
                                current = updated
                                refresh()
                                streamingText = ""
                                status = when (token.reason) {
                                    FinishReason.STOP -> if (completionTokens > 0) "%.1f tok/s · %d tokens".format(tps, completionTokens) else null
                                    FinishReason.LENGTH -> "stopped at the token limit"
                                    FinishReason.CANCELLED -> "stopped"
                                    FinishReason.ERROR -> "generation failed — see logcat"
                                }
                            }
                        }
                    }
            } catch (t: Throwable) {
                app.karin.app.diagnostic.DiagnosticLog.error(
                    "CHAT", "generation failed", t,
                    "engine" to if (useCloud) "cloud:${cloud.model}" else (entry?.fileName ?: "?"),
                )
                error = "generation: ${t.message}"
            } finally {
                busy = false
            }
        }
    }

    fun stop() {
        job?.cancel()
        busy = false
        status = "stopped"
    }

    // ── the cloud model (D-093) ──────────────────────────────────────────────

    fun editCloudUrl(value: String) { cloudUrl = value }

    fun editCloudKey(value: String) { cloudKey = value }

    fun editCloudModel(value: String) { cloudModel = value }

    /**
     * Saves the address/key/model and switches the chat to the cloud — or back to the phone.
     *
     * A refused save leaves the old settings alone and says why: a half-typed key that silently replaced a
     * working one would look exactly like "the cloud stopped working".
     */
    fun applyCloud(enabled: Boolean) {
        val current = session.cloudChat.get()
        val next = current.copy(
            enabled = enabled,
            url = cloudUrl.trim(),
            key = cloudKey.trim(),
            model = cloudModel.trim().ifBlank { "karin-chat" },
        )
        if (enabled) {
            val problem = next.problem()
            if (problem != null) {
                cloudStatus = problem
                error = problem
                return
            }
        }
        session.cloudChat.set(next)
        cloudUrl = next.url
        cloudKey = next.key
        cloudModel = next.model
        cloudStatus = if (enabled) "cloud: ${next.model} at ${next.host}" else "answers from this phone"
        app.karin.app.diagnostic.DiagnosticLog.event(
            "CHAT", "cloud settings applied",
            "enabled" to enabled, "host" to next.host, "model" to next.model, "stream" to next.stream,
        )
        refresh()
    }

    /** `GET /karin/health` — is the URL right, is the key right, which models does it offer? */
    fun testCloud() {
        cloudStatus = "asking ${session.cloudChat.get().host}…"
        scope.launch {
            val engine = app.karin.app.chat.CloudLlmEngine { session.cloudChat.get() }
            val health = engine.health()
            cloudStatus = health.message
        }
    }
}

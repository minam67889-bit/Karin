package app.karin.app.chat

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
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

    /** Labels of the records the last answer was built from (D-073). Empty means unsourced. */
    var sources by mutableStateOf<List<String>>(emptyList()); private set
    var conversations by mutableStateOf(session.chats.list()); private set
    var current by mutableStateOf<Conversation?>(null); private set
    var streamingText by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var status by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var loadedModelId by mutableStateOf<String?>(null); private set
    var importProgress by mutableStateOf<Float?>(null); private set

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

    fun send(text: String) {
        val entry = selectedModel ?: run { error = "Import a .gguf model first."; return }
        // Refuse anything that is not a chat model by name *and* by kind (D-092). llama.cpp aborts on an
        // embedding GGUF instead of returning an error, and an abort closes the app with no message.
        if (entry.modelKind != app.karin.app.model.ModelKind.LLM) {
            error = "${entry.fileName} is a ${entry.kind.lowercase()} file, not a chat model — open Models and change its kind"
            return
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

        busy = true; error = null; status = "loading model…"; streamingText = ""
        job = scope.launch {
            // Reported inside the coroutine because retrieval is suspend once an embedding model is
            // involved (D-077); the list is exactly what the engine is about to be given.
            sources = runCatching {
                session.retriever.retrieve(text, limit = 6).map { it.sourceLabel }.distinct()
            }.getOrDefault(emptyList())
            val load = session.chatEngine.ensureLoaded(entry)
            if (load.isFailure) {
                busy = false; status = null
                app.karin.app.diagnostic.DiagnosticLog.error(
                    "CHAT", "chat model failed to load", load.exceptionOrNull(), "model" to entry.fileName,
                )
                error = "engine: ${load.exceptionOrNull()?.message}"
                return@launch
            }
            loadedModelId = entry.id
            status = null
            val started = System.currentTimeMillis()
            var completionTokens = 0
            val buffer = StringBuilder()

            try {
                session.chatEngine
                    .stream(entry, updated.copy(messages = updated.messages.dropLast(1)), text.trim(), session.cards.coreCards())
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
                app.karin.app.diagnostic.DiagnosticLog.error("CHAT", "generation failed", t, "model" to entry.fileName)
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
}

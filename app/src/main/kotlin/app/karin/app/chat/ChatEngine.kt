package app.karin.app.chat

import app.karin.domain.port.ChatTemplate
import app.karin.domain.port.ContextBlock
import app.karin.domain.port.EngineMode
import app.karin.domain.port.LoadParams
import app.karin.domain.port.ModelDescriptor
import app.karin.domain.port.PromptRequest
import app.karin.domain.port.Token
import app.karin.domain.port.Turn
import app.karin.domain.port.TrustLabel
import app.karin.engine.llm.LlamaEngine
import app.karin.app.memory.Card
import app.karin.app.model.ModelEntry
import app.karin.app.model.ModelManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Turns a conversation into a prompt and runs it. The engine itself stays a port; this class is
 * the only place that knows about prompt budgets, templates and how cards become context.
 */
class ChatEngine(
    private val engine: LlamaEngine,
    private val models: ModelManager,
) {
    data class Stats(val promptTokens: Int, val completionTokens: Int)

    suspend fun ensureLoaded(entry: ModelEntry, threads: Int = 4): Result<Unit> {
        val descriptor = ModelDescriptor(
            id = entry.id,
            role = ModelDescriptor.Role.CHAT,
            displayName = entry.id,
            sha256 = entry.sha256,
            sizeBytes = entry.sizeBytes,
            paramsB = null,
            quant = null,
            contextMax = entry.contextSize,
            licenseId = "user-imported",
            minRamGb = 0,
        )
        val verify = engine.verify(descriptor)
        if (verify is app.karin.domain.port.VerifyResult.Failed) {
            return Result.failure(IllegalStateException("model check failed: ${verify.reason}"))
        }
        return engine.load(descriptor, LoadParams(contextSize = entry.contextSize, threads = threads))
    }

    fun isLoaded(): Boolean = engine.isLoaded()

    fun stream(
        entry: ModelEntry,
        conversation: Conversation,
        userText: String,
        coreCards: List<Card>,
        maxTokens: Int = 512,
    ): Flow<Token> = flow {
        val budgetChars = maxOf(600, entry.contextSize * 3 - userText.length - maxTokens * 3)
        val history = ArrayDeque<StoredMessage>()
        var used = 0
        for (message in conversation.messages.asReversed()) {
            used += message.text.length
            if (used > budgetChars) break
            history.addFirst(message)
        }

        val request = PromptRequest(
            system = systemPrompt(conversation),
            blocks = coreCards.map { card ->
                ContextBlock(
                    id = card.id,
                    sourceLabel = "${card.kind.lowercase()}:${card.title}",
                    text = card.body.ifBlank { card.title },
                    trust = TrustLabel.OBSERVED,
                )
            },
            history = history.map {
                Turn(
                    role = if (it.role == "user") Turn.Role.USER else Turn.Role.ASSISTANT,
                    text = it.text,
                )
            },
            user = userText,
            maxTokens = maxTokens,
            template = runCatching { ChatTemplate.valueOf(entry.template) }.getOrDefault(ChatTemplate.CHATML),
        )
        engine.stream(request, EngineMode.INTERACTIVE).collect { emit(it) }
    }

    private fun systemPrompt(conversation: Conversation): String = buildString {
        append(
            "You are Karin, a private assistant running entirely on this phone. " +
                "No network, no cloud. Answer in the language the user writes in — Persian, English, " +
                "or the same mix of both — and never translate their words into a third language. " +
                "Use the retrieved context below when it is relevant; if it is not, say so plainly " +
                "instead of inventing details.",
        )
    }
}

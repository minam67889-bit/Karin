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
    /** Where the answer's evidence comes from: cards, transcripts, Telegram (D-073). */
    private val retriever: ContextRetriever = ContextRetriever.Empty,
    /**
     * The same port, answered by a cloud endpoint (D-093). Null when the app was built without one, so a
     * missing cloud never becomes a crash — [streamCloud] says so in words instead. The concrete type is
     * deliberate: only the cloud engine speaks the tool protocol (D-100), and the on-device engine does not
     * implement it, so typing this as the port would have made the tool call unreachable at compile time.
     */
    private val cloud: CloudLlmEngine? = null,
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
        pinned: List<ContextHit> = emptyList(),
    ): Flow<Token> = flow {
        val budgetChars = maxOf(600, entry.contextSize * 3 - userText.length - maxTokens * 3)
        val request = buildRequest(
            conversation = conversation,
            userText = userText,
            coreCards = coreCards,
            budgetChars = budgetChars,
            template = runCatching { ChatTemplate.valueOf(entry.template) }.getOrDefault(ChatTemplate.CHATML),
            maxTokens = maxTokens,
            onDevice = true,
            pinned = pinned,
        )
        engine.stream(request, EngineMode.INTERACTIVE).collect { emit(it) }
    }

    /**
     * The same question, asked of a cloud model (D-093).
     *
     * Deliberately identical in shape to [stream]: the conversation, the retrieved context and the
     * history budget go through the same [buildRequest], so switching engines cannot silently change
     * what the model is told. Only the budget differs — a hosted model has room for far more context
     * than 4k tokens, and the owner's transcripts are the reason he wants an answer at all.
     */
    fun streamCloud(
        conversation: Conversation,
        userText: String,
        coreCards: List<Card>,
        maxTokens: Int = 512,
        pinned: List<ContextHit> = emptyList(),
    ): Flow<Token> = flow {
        val remote = cloud ?: error("no cloud model is configured in this build")
        val request = buildRequest(
            conversation = conversation,
            userText = userText,
            coreCards = coreCards,
            budgetChars = CLOUD_BUDGET_CHARS,
            template = ChatTemplate.CHATML,
            maxTokens = maxTokens,
            onDevice = false,
            pinned = pinned,
        )
        remote.stream(request, EngineMode.INTERACTIVE).collect { emit(it) }
    }

    /**
     * The request a tool round needs, built by the same code the streaming path uses, so a round trip cannot
     * quietly change what the model is told (D-100).
     */
    suspend fun cloudRequest(
        conversation: Conversation,
        userText: String,
        coreCards: List<Card>,
        pinned: List<ContextHit>,
        maxTokens: Int = 700,
        toolsNote: Boolean = false,
    ): PromptRequest = buildRequest(
        conversation = conversation,
        userText = userText,
        coreCards = coreCards,
        budgetChars = CLOUD_BUDGET_CHARS,
        template = ChatTemplate.CHATML,
        maxTokens = maxTokens,
        onDevice = false,
        pinned = pinned,
        toolsNote = toolsNote,
    )

    /** One non-streaming round: prose, or a request for tools the phone must run. */
    suspend fun cloudComplete(
        request: PromptRequest,
        tools: kotlinx.serialization.json.JsonArray?,
        userOverride: String?,
        extraMessages: List<kotlinx.serialization.json.JsonObject>,
    ): CloudTurn {
        val remote = cloud ?: error("no cloud model is configured in this build")
        return remote.complete(request, tools, userOverride, extraMessages)
    }

    /** One place that decides what the model is told; both engines go through it. */
    private suspend fun buildRequest(
        conversation: Conversation,
        userText: String,
        coreCards: List<Card>,
        budgetChars: Int,
        template: ChatTemplate,
        maxTokens: Int,
        onDevice: Boolean,
        pinned: List<ContextHit> = emptyList(),
        toolsNote: Boolean = false,
    ): PromptRequest {
        val history = ArrayDeque<StoredMessage>()
        var used = 0
        for (message in conversation.messages.asReversed()) {
            used += message.text.length
            if (used > budgetChars) break
            history.addFirst(message)
        }
        return PromptRequest(
            system = systemPrompt(conversation, onDevice, toolsNote),
            blocks = buildContext(coreCards, userText, pinned),
            history = history.map {
                Turn(
                    role = if (it.role == "user") Turn.Role.USER else Turn.Role.ASSISTANT,
                    text = it.text,
                )
            },
            user = userText,
            maxTokens = maxTokens,
            template = template,
        )
    }

    /**
     * Pinned cards first (they are the user's own instructions), then retrieval over the transcripts
     * and synced Telegram messages. Everything goes through ContextAssembler, so each block keeps a
     * `<data id=…>` fence and a source label — an answer that cannot name its source is visibly
     * unsourced rather than confident (docs/MEMORY_ENGINE.md §5.4).
     */
    private suspend fun buildContext(
        coreCards: List<Card>,
        query: String,
        pinned: List<ContextHit> = emptyList(),
    ): List<ContextBlock> {
        val forced = pinned.map { hit ->
            ContextBlock(
                id = hit.id,
                sourceLabel = hit.sourceLabel,
                text = hit.text,
                trust = hit.trust,
            )
        }
        val fromCards = coreCards.map { card ->
            ContextBlock(
                id = card.id,
                sourceLabel = "${card.kind.lowercase()}:${card.title}",
                text = card.body.ifBlank { card.title },
                trust = TrustLabel.OBSERVED,
            )
        }
        val retrieved: List<ContextHit> = runCatching { retriever.retrieve(query, limit = 6) }
            .getOrElse { emptyList() }
        val extra = retrieved.map { hit ->
            ContextBlock(
                id = hit.id,
                sourceLabel = hit.sourceLabel,
                text = hit.text,
                trust = hit.trust,
            )
        }
        // The owner's explicit choice comes first: a message they pointed at outranks anything found by
        // ranking, and `distinctBy` keeps the first occurrence.
        return (forced + fromCards + extra).distinctBy { it.id }
    }

    /**
     * What the model is told it is — and it must be true, or the model will describe itself as something it
     * is not. Before D-093 every prompt said "running entirely on this phone, no network, no cloud"; with a
     * cloud model that sentence was simply false, and a false premise is the cheapest way to get a
     * confidently wrong answer about the app itself.
     */
    private fun systemPrompt(
        conversation: Conversation,
        onDevice: Boolean,
        toolsNote: Boolean = false,
    ): String = buildString {
        append("You are Karin, the personal assistant of the person writing to you. ")
        append(
            if (onDevice) {
                "You run entirely on their phone: no network, no cloud, and nothing you are told leaves the " +
                    "device. "
            } else {
                "You run on a server the owner controls; only what is written in this conversation reaches " +
                    "it. Do not claim to be running on the phone. "
            },
        )
        append(
            "Answer in the language the user writes in — Persian, English, or the same mix of both — and " +
                "never translate their words into a third language. Use the retrieved context below when it " +
                "is relevant; if it is not, say so plainly instead of inventing details.",
        )
        if (toolsNote) {
            // Said up front so the first round rarely needs the help call (D-101) — but the tools themselves are
            // listed in the request, and `karin_help` describes them in full, so this block stays short.
            append(
                " Tools are available: you can list the owner's Telegram chats, read one chat's messages " +
                    "(filtered to their own messages or to one sender), search stored messages, look up a chat's " +
                    "details, and search their memory. The phone runs these, not you; nothing is sent or " +
                    "changed. Call `karin_help` if you are unsure of a tool's exact arguments, and never say " +
                    "you have no access without trying a tool first.",
            )
        }
    }

    companion object {
        /**
         * How much of the conversation a cloud model gets. ~8k tokens of text; the endpoint trims further if
         * it must, and a truncated history is visible in the answer rather than a silent context error.
         */
        const val CLOUD_BUDGET_CHARS: Int = 24_000
    }
}

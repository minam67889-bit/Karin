package app.karin.app.chat

import app.karin.app.memory.CardStore
import app.karin.app.speech.TranscriptRecord
import app.karin.app.speech.SemanticIndex
import app.karin.app.speech.TranscriptStore
import app.karin.app.telegram.TelegramStore
import app.karin.common.Bilingual
import app.karin.domain.port.TrustLabel

/**
 * One piece of the owner's life offered to the model, with the id an answer can cite.
 */
data class ContextHit(
    val id: String,
    val sourceLabel: String,
    val text: String,
    val trust: TrustLabel,
    val score: Double,
)

/**
 * Which of the owner's own records go into a prompt (D-073).
 *
 * This is the "the main model gets its information" half of the product: the model itself is a stock
 * GGUF with no knowledge of this person, so everything it can honestly say about them comes from here.
 *
 * Ranking is deliberately boring — term overlap over the same Persian/English fold used everywhere
 * else — because it must be explainable when a wrong answer is traced back. Embeddings come later,
 * behind this same interface.
 */
interface ContextRetriever {

    suspend fun retrieve(query: String, limit: Int): List<ContextHit>

    object Empty : ContextRetriever {
        override suspend fun retrieve(query: String, limit: Int): List<ContextHit> = emptyList()
    }
}

/**
 * Searches what actually exists on the phone: captured speech transcripts, the owner's cards and
 * synced Telegram messages. «سلام» and «سَلام» fold to the same term, so a Persian query finds a
 * message typed with different diacritics.
 */
class SessionRetriever(
    private val transcripts: TranscriptStore,
    private val cards: CardStore,
    private val telegram: TelegramStore,
    /** Null when no embedding model is chosen: search degrades to terms, visibly. */
    private val semantic: SemanticIndex? = null,
    private val recentWindowMs: Long = 30L * 24 * 60 * 60 * 1000,
) : ContextRetriever {

    override suspend fun retrieve(query: String, limit: Int): List<ContextHit> {
        val terms = Bilingual.searchTokens(query, limit = 12).toSet()
        if (terms.isEmpty()) return recent(limit)
        // Sentence vectors find «امضا نکردم» for «قرارداد», which term overlap never can. Weighted
        // below an exact term match: semantic similarity is a hint, a shared word is evidence.
        val semanticScores = semantic?.rank(query, limit = limit * 4) ?: emptyMap()

        val scored = mutableListOf<ContextHit>()

        for (card in cards.all()) {
            val text = (card.title + " " + card.body).trim()
            val score = overlap(terms, text)
            if (score > 0) {
                scored += ContextHit(
                    id = "card:${card.id}",
                    sourceLabel = "card",
                    text = text,
                    trust = TrustLabel.OBSERVED,
                    score = score + 0.5,   // the owner wrote this down on purpose
                )
            }
        }

        for (record in transcripts.list().take(500)) {
            val lexical = overlap(terms, record.text)
            val cosine = semanticScores["speech:${record.segmentId}"] ?: 0.0
            val score = maxOf(lexical, cosine * SEMANTIC_WEIGHT)
            if (score > 0) scored += record.toHit(score)
        }

        val now = System.currentTimeMillis()
        // Two ways a chat can enter the prompt without a word in common with the question (D-094), because
        // the owner asked for the assistant to fetch a conversation when it is relevant rather than to drown
        // in everything that was ever stored:
        //
        //  * **warm chats** — the people he named. Their newest lines are always present, a few each, so
        //    "what did she say about the flat" works without quoting her words;
        //  * **mentioned chats** — a chat whose title appears in the question is read on the spot. This is
        //    the deterministic half of "the model fetches the chat it wants"; the fully model-driven version
        //    needs tool calling and is recorded as KI-53 instead of being faked here.
        val mentionedChats = mentionedChats(query)
        val pinnedChats = telegram.warmChats() + mentionedChats
        if (pinnedChats.isNotEmpty()) {
            val newestByChat = telegram.messages()
                .filter { it.chatId in pinnedChats && it.text.isNotBlank() }
                .sortedByDescending { it.dateMs }
                .groupBy { it.chatId }
            for ((chatId, messages) in newestByChat) {
                val isMentioned = chatId in mentionedChats
                val take = if (isMentioned) 8 else 3
                val title = telegram.chat(chatId)?.title
                messages.take(take).forEach { message ->
                    scored += ContextHit(
                        id = "tg:${message.chatId}:${message.id}",
                        sourceLabel = "telegram:" + (title ?: message.chatId.toString()) +
                            if (isMentioned) " (asked about)" else " (kept warm)",
                        text = message.text,
                        trust = TrustLabel.OBSERVED,
                        // Below an exact term match (1.0) and above a weak cosine: presence is evidence,
                        // but a message that also matches the words should still win.
                        score = if (isMentioned) 0.8 else 0.55,
                    )
                }
            }
        }

        // Only chats the owner marked "in memory" (D-080). A group full of forwards can be stored and
        // still be none of the assistant's business; nothing unmarked ever reaches a prompt.
        val chosen = telegram.selectedChats()
        // TelegramStore.messages() is already sorted newest-first; calling asReversed() previously
        // scanned the 1,000 OLDEST messages and dropped every single one past 30 days.
        val telegramMessages = if (chosen.isEmpty()) emptyList() else telegram.messages()
        val chatTitles = telegram.chats().associate { it.id to it.title }
        for (message in telegramMessages.take(2_500)) {
            if (message.chatId !in chosen || message.text.isBlank()) continue
            val lexical = overlap(terms, message.text)
            val cosine = semanticScores["tg:${message.chatId}:${message.id}"] ?: 0.0
            val base = maxOf(lexical, cosine * SEMANTIC_WEIGHT)
            if (base <= 0) continue
            // Soft recency boost instead of a hard 30-day cliff so older memories stay retrievable.
            val ageMs = (now - message.dateMs).coerceAtLeast(0L)
            val recencyFactor = if (ageMs <= recentWindowMs) 1.0 else 0.85
            val title = chatTitles[message.chatId]?.takeIf { it.isNotBlank() } ?: message.chatId.toString()
            scored += ContextHit(
                id = "tg:${message.chatId}:${message.id}",
                sourceLabel = "telegram:$title",
                text = message.text,
                trust = TrustLabel.OBSERVED,
                score = base * recencyFactor,
            )
        }

        // Deduplicate hits that matched both as a warm/mentioned message and via lexical search,
        // keeping the highest score so the prompt budget is never wasted on duplicates.
        return scored
            .groupBy { it.id }
            .map { (_, group) -> group.maxBy { it.score } }
            .sortedByDescending { it.score }
            .take(limit)
    }

    private companion object {
        /** A cosine of 1.0 must still lose to an exact term match (which scores 1.0 + 0.5 for cards). */
        const val SEMANTIC_WEIGHT = 0.7

        /** Title words too common to mean "this chat" on their own. */
        val STOP_WORDS = setOf("the", "and", "chat", "group", "کاربر", "گروه", "چت")
    }

    /**
     * Which stored chats the question names.
     *
     * Deliberately mechanical: a title word of three characters or more that appears in the question. A
     * model-facing "fetch chat X" tool would be better and is coming (KI-53); in the meantime, guessing from
     * the title is predictable, explainable, and cannot fetch a chat the owner never selected.
     */
    private fun mentionedChats(query: String): Set<Long> {
        if (query.isBlank()) return emptySet()
        val queryTokens = Bilingual.searchTokens(query, limit = 32).toSet()
        val selected = telegram.selectedChats()
        return telegram.chats()
            .asSequence()
            .filter { it.id in selected }
            .filter { chat ->
                val titleTokens = Bilingual.searchTokens(chat.title, limit = 8)
                    .filter { it.length >= 3 && it !in STOP_WORDS }
                titleTokens.isNotEmpty() && titleTokens.any { it in queryTokens }
            }
            .map { it.id }
            .take(3)
            .toSet()
    }

    /** Empty query: the most recent speech, which is still better than no context at all. */
    private fun recent(limit: Int): List<ContextHit> = transcripts.list().take(limit).map { it.toHit(0.1) }

    private fun TranscriptRecord.toHit(score: Double): ContextHit = ContextHit(
        id = "speech:$segmentId",
        sourceLabel = "speech:" + (language ?: "mixed"),
        text = text,
        trust = TrustLabel.OBSERVED,
        score = score,
    )

    private fun overlap(terms: Set<String>, text: String): Double {
        val words = Bilingual.searchTokens(text, limit = 64).toSet()
        if (words.isEmpty()) return 0.0
        val hits = terms.count { it in words }
        return hits.toDouble() / terms.size
    }
}

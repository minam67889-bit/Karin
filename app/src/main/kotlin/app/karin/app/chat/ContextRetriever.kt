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
        // Only chats the owner marked "in memory" (D-080). A group full of forwards can be stored and
        // still be none of the assistant's business; nothing unmarked ever reaches a prompt.
        val chosen = telegram.selectedChats()
        val telegramMessages = if (chosen.isEmpty()) emptyList() else telegram.messages()
        for (message in telegramMessages.asReversed().take(1_000)) {
            if (message.chatId !in chosen) continue
            if (message.text.isBlank() || now - message.dateMs > recentWindowMs) continue
            val lexical = overlap(terms, message.text)
            val cosine = semanticScores["tg:${message.chatId}:${message.id}"] ?: 0.0
            val score = maxOf(lexical, cosine * SEMANTIC_WEIGHT)
            if (score > 0) {
                scored += ContextHit(
                    id = "tg:${message.chatId}:${message.id}",
                    sourceLabel = "telegram:" + (message.language ?: "mixed"),
                    text = message.text,
                    trust = TrustLabel.OBSERVED,
                    score = score,
                )
            }
        }

        return scored.sortedByDescending { it.score }.take(limit)
    }

    private companion object {
        /** A cosine of 1.0 must still lose to an exact term match (which scores 1.0 + 0.5 for cards). */
        const val SEMANTIC_WEIGHT = 0.7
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

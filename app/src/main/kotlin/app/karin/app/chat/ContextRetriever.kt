package app.karin.app.chat

import app.karin.app.memory.Card
import app.karin.app.memory.CardStore
import app.karin.app.speech.TranscriptRecord
import app.karin.app.speech.TranscriptStore
import app.karin.app.telegram.TelegramStore
import app.karin.common.Bilingual
import app.karin.domain.port.TrustLabel

/**
 * Which pieces of the owner's own life go into a prompt (D-073).
 *
 * This is the "main model gets its information" half of the product: the model itself is a stock GGUF
 * with no knowledge of this person, so everything it can honestly say about them comes from here.
 *
 * Ranking is deliberately boring — term overlap, recency, kind — because it must be explainable when a
 * wrong answer is traced back. Embeddings come later, on top of the same interface.
 */
interface ContextRetriever {

    data class Hit(
        val id: String,
        val sourceLabel: String,
        val text: String,
        val trust: TrustLabel,
        val score: Double,
    )

    fun retrieve(query: String, limit: Int): List<Hit>

    object Empty : ContextRetriever {
        override fun retrieve(query: String, limit: Int): List<Hit> = emptyList()
    }
}

/**
 * Searches what actually exists on the phone: captured speech transcripts and synced Telegram
 * messages. Persian text is matched on normalised terms so «سلام» and «سَلام» find the same message.
 */
class SessionRetriever(
    private val transcripts: TranscriptStore,
    private val cards: CardStore,
    private val telegram: TelegramStore,
    private val recentWindowMs: Long = 30L * 24 * 60 * 60 * 1000,
) : ContextRetriever {

    override fun retrieve(query: String, limit: Int): List<Hit> {
        val terms = Bilingual.searchTokens(query, limit = 12).toSet()
        if (terms.isEmpty()) return recent(limit)

        val scored = mutableListOf<Hit>()

        for (card in cards.list()) {
            val text = card.title + " " + card.body
            val score = overlap(terms, text)
            if (score > 0) {
                scored += ContextRetriever.Hit(
                    id = "card:${card.id}",
                    sourceLabel = "card:${card.title}",
                    text = text.trim(),
                    trust = TrustLabel.OBSERVED,
                    score = score + 0.5,   // the owner wrote this down on purpose
                )
            }
        }

        for (record in transcripts.list().take(500)) {
            val score = overlap(terms, record.text)
            if (score > 0) scored += record.toHit(score)
        }

        val now = System.currentTimeMillis()
        for (message in telegram.messages().asReversed().take(1_000)) {
            if (now - message.dateMs > recentWindowMs) continue
            val score = overlap(terms, message.text)
            if (score > 0) {
                scored += ContextRetriever.Hit(
                    id = "tg:${message.chatId}:${message.id}",
                    sourceLabel = "telegram:${message.direction.name.lowercase()}",
                    text = message.text,
                    trust = TrustLabel.OBSERVED,
                    score = score,
                )
            }
        }

        return scored.sortedByDescending { it.score }.take(limit)
    }

    /** Empty query: the most recent things said, which is still better than no context at all. */
    private fun recent(limit: Int): List<Hit> =
        transcripts.list().take(limit).map { it.toHit(0.1) }

    private fun TranscriptRecord.toHit(score: Double): ContextRetriever.Hit = ContextRetriever.Hit(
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

    @Suppress("unused")
    private fun Card.headline(): String = title.ifBlank { body.take(40) }
}

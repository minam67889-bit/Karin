package app.karin.app.telegram

import app.karin.app.chat.ContextHit
import app.karin.domain.port.TrustLabel

/**
 * Turns "the owner pointed at this message" into the exact context block the assistant receives (D-095).
 *
 * Two rules, both from corrections this project already paid for:
 * - **The owner's finger is stronger than a ranking.** A message they tapped is included even when its words
 *   never appear in the question, and it is labelled so the answer can cite it.
 * - **A message is never alone.** Two lines either side are what make "what did she mean" answerable; the
 *   anchor without its answer is a riddle.
 *
 * Pure functions over stored messages so the shape of the prompt is testable without a phone, a network or a
 * model.
 */
object TelegramContext {

    /** Context id shape: stable, unique, and human-readable in the log when an answer is traced back. */
    fun id(chatId: Long, messageId: Long): String = "tg:$chatId:$messageId"

    fun label(chatTitle: String): String = "telegram:${chatTitle.ifBlank { "chat" }}"

    /**
     * The anchored message with [radius] lines either side, in time order, as one context block.
     *
     * One block rather than one per message: the transcript is a single citation, and splitting it would let
     * a model quote half a conversation as if it were the whole.
     */
    fun around(
        chatTitle: String,
        messages: List<StoredTelegramMessage>,
        anchorId: Long,
        radius: Int = 2,
    ): List<ContextHit> {
        val ordered = messages.sortedBy { it.dateMs }
        val index = ordered.indexOfFirst { it.id == anchorId }
        if (index < 0) return emptyList()
        val from = (index - radius).coerceAtLeast(0)
        val to = (index + radius + 1).coerceAtMost(ordered.size)
        val window = ordered.subList(from, to)
        return listOf(
            ContextHit(
                id = id(window.first().chatId, window.first().id) + "-" + window.last().id,
                sourceLabel = label(chatTitle) + " · around one message",
                text = render(window),
                trust = TrustLabel.OBSERVED,
                score = 1.0,
            ),
        )
    }

    /** The newest [count] lines of one chat — what "summarise this conversation" is allowed to see. */
    fun recent(
        chatTitle: String,
        messages: List<StoredTelegramMessage>,
        count: Int = 40,
    ): List<ContextHit> {
        if (messages.isEmpty()) return emptyList()
        val window = messages.sortedBy { it.dateMs }.takeLast(count)
        val text = buildString {
            append("The newest ${window.size} messages of the chat «${chatTitle.ifBlank { "chat" }}», oldest first.\n")
            render(window).let { append(it) }
        }
        return listOf(
            ContextHit(
                id = "tg-chat:${window.first().chatId}:${window.first().id}-${window.last().id}",
                sourceLabel = label(chatTitle) + " · ${window.size} messages",
                text = text,
                trust = TrustLabel.OBSERVED,
                score = 1.0,
            ),
        )
    }

    /** One line per message, speaker first: a transcript with no speaker is a rumour. */
    fun render(messages: List<StoredTelegramMessage>): String = buildString {
        for (message in messages) {
            append(if (message.outgoing) "me: " else "them: ")
            append(message.text.replace('\n', ' ').trim())
            append('\n')
        }
    }

    // ── the questions the UI asks on the owner's behalf ──────────────────────
    // Written in Persian because the owner writes in Persian and the model answers in the language it is
    // addressed in; an English instruction here produced English answers to Persian questions.

    fun questionAbout(chatTitle: String): String =
        "این پیام از چت «${chatTitle.ifBlank { "تلگرام" }}» را بخوان: طرف چه میخواهد، و اگر جوابی لازم است " +
            "یک پیش‌نویس کوتاه و محترمانه بنویس. چیزی که در پیام‌ها نیست را از خودت نساز."

    fun questionSummarise(chatTitle: String): String =
        "این گفت‌وگو را بخوان و کوتاه بگو: چه شده، چه تصمیمی گرفته شده، و چه کاری از من مانده. " +
            "اگر چیزی روشن نیست، همان را بگو — حدس نزن."

    fun questionDraftReply(chatTitle: String): String =
        "برای آخرین پیام این گفت‌وگو یک جواب کوتاه بنویس، به همان زبان و لحن خودم. فقط متن جواب را بده."
}

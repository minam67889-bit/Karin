package app.karin.app.telegram

import app.karin.app.chat.TelegramReadPort

/**
 * The assistant's read-only window into Telegram (D-100, D-101).
 *
 * Deliberate limits: it can only reach chats this phone already knows the *name* of, it honours the owner's chat
 * selection (D-080) whenever he has made one, it returns only text that is already stored — or, for a chat that
 * has never been opened, downloads one bounded page exactly as the Telegram tab's own "Fetch newest" would — and
 * it cannot send, delete, react, or open a chat the account has not got. Reading is the feature; writing stays
 * off (D-030).
 */
class TelegramToolPort(
    private val store: TelegramStore,
    private val engine: TelegramEngine,
) : TelegramReadPort {

    /**
     * The selection rule (D-080) is kept: a chat the owner deliberately left out never reaches the model. An
     * empty selection means he has not chosen yet, and then everything stored is fair game — refusing everything
     * on a default would look like the same "no access" answer this whole feature exists to remove.
     */
    // Fail-closed (D-080): only chats the owner explicitly marked "In Memory" may reach the cloud model.
    private fun allowed(): Set<Long> = store.selectedChats()

    private fun permitted(chatId: Long): Boolean = chatId in allowed()

    override fun chats(): List<TelegramReadPort.ToolChat> {
        val allowed = allowed()
        return store.chats()
            .filter { it.id in allowed }
            .map { chat ->
                TelegramReadPort.ToolChat(
                    id = chat.id,
                    title = chat.title.ifBlank { "chat ${chat.id}" },
                    kind = chat.kind.lowercase(),
                )
            }
    }

    override fun stored(chatId: Long): Int = store.messageCount(chatId)

    override suspend fun page(
        chatId: Long,
        limit: Int,
        beforeId: Long?,
        fromSelf: Boolean?,
        fromSender: Long?,
        download: Boolean,
    ): List<StoredTelegramMessage> {
        if (!permitted(chatId)) return emptyList()
        if (download) {
            // The same call the owner's own button makes, with the same flood-wait behaviour; a failure is not
            // fatal because whatever is already stored is still worth reading.
            app.karin.app.diagnostic.DiagnosticLog.event(
                "TELEGRAM", "tool downloads a chat", "chat" to chatId, "limit" to limit,
            )
            runCatching { engine.fetchNewest(chatId, limit = limit.coerceAtMost(50)) }
        }
        var messages = store.messages(chatId).sortedBy { it.dateMs }
        if (beforeId != null) messages = messages.filter { it.id < beforeId }
        if (fromSelf == true) messages = messages.filter { it.outgoing }
        if (fromSender != null) messages = messages.filter { it.senderId == fromSender }
        return messages.takeLast(limit)
    }

    override fun search(
        query: String,
        chatId: Long?,
        limit: Int,
    ): List<Pair<TelegramReadPort.ToolChat, StoredTelegramMessage>> {
        val titles = chats().associateBy { it.id }
        val needle = query.trim()
        if (needle.isBlank()) return emptyList()
        return store.messages()
            .asSequence()
            .filter { it.chatId in titles }
            .filter { chatId == null || it.chatId == chatId }
            .filter { it.text.contains(needle, ignoreCase = true) }
            .sortedByDescending { it.dateMs }
            .take(limit)
            .mapNotNull { message -> titles[message.chatId]?.let { it to message } }
            .toList()
    }
}

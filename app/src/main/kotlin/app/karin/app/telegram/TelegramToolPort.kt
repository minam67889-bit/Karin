package app.karin.app.telegram

import app.karin.app.chat.TelegramReadPort

/**
 * The assistant's read-only window into Telegram (D-100).
 *
 * Two deliberate limits: it can only read chats this phone already knows the *name* of, and it can only ever
 * return text that is already stored — or, for a chat that has never been opened, download the newest page once
 * and store it, exactly as the Telegram tab would. It cannot send, delete, react or open a chat the account has
 * not got. Reading is the feature; writing stays off (D-030).
 */
class TelegramToolPort(
    private val store: TelegramStore,
    private val engine: TelegramEngine,
) : TelegramReadPort {

    override fun titles(): List<Pair<Long, String>> =
        store.chats().map { it.id to it.title.ifBlank { "chat ${it.id}" } }

    override fun isEmpty(chatId: Long): Boolean = store.messages(chatId).isEmpty()

    override suspend fun read(chatRef: String, limit: Int): List<StoredTelegramMessage>? {
        val chats = store.chats()
        val ref = chatRef.trim()
        if (ref.isEmpty()) return null
        // A numeric id first (unambiguous), then an exact title, then the shortest title containing the words —
        // "Ali" should find «Ali Rezaei» without dragging in every group that mentions him.
        val match = ref.toLongOrNull()?.let { id -> chats.firstOrNull { it.id == id } }
            ?: chats.firstOrNull { it.title.equals(ref, ignoreCase = true) }
            ?: chats.filter { it.title.contains(ref, ignoreCase = true) }.minByOrNull { it.title.length }
            ?: return null

        var stored = store.messages(match.id)
        if (stored.size < limit || stored.isEmpty()) {
            // Same call the owner's own "Fetch newest" button makes, with the same flood-wait behaviour; a
            // failure here is not fatal because whatever is already stored is still worth reading.
            app.karin.app.diagnostic.DiagnosticLog.event(
                "TELEGRAM", "tool asked for a chat", "chat" to match.title, "stored" to stored.size, "limit" to limit,
            )
            runCatching { engine.fetchNewest(match.id, limit = limit.coerceAtMost(50)) }
            stored = store.messages(match.id)
        }
        return stored.sortedBy { it.dateMs }
    }
}

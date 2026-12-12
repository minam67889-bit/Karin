package app.karin.app.telegram

import app.karin.app.store.EncryptedJson
import app.karin.telegram.ChatKind
import app.karin.telegram.TelegramChat
import app.karin.telegram.TelegramMessage
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

@Serializable
data class StoredTelegramMessage(
    val id: Long,
    val chatId: Long,
    val senderId: Long? = null,
    val dateMs: Long,
    val text: String,
    val language: String? = null,     // fa / en / null (mixed) — set by the bilingual layer
    val storedAtMs: Long = 0,
    /** Owner's own message → right-hand bubble. Defaults to false so older files still read. */
    val outgoing: Boolean = false,
    val edited: Boolean = false,
)

@Serializable
data class StoredChat(
    val id: Long,
    val title: String,
    val kind: String,
    val newestMessageMs: Long = 0,
    val messageCount: Int = 0,
    /** Persisted sync cursors so incremental sync and deep backfill resume across restarts. */
    val newestLoadedMsgId: Long? = null,
    val oldestLoadedMsgId: Long? = null,
    val fullyBackfilled: Boolean = false,
    val floodWaitUntilMs: Long? = null,
)

@Serializable
data class TelegramCredentials(val apiId: Int, val apiHash: String)

/**
 * Telegram content, encrypted at rest like every other document (D-053).
 *
 * The API id/hash live here rather than in `BuildConfig`: they are app credentials, not source code,
 * and putting them in the repository would make every clone share the owner's quota and identity.
 */
class TelegramStore(private val store: EncryptedJson) {

    private val messages = "telegram_messages.json"
    private val chats = "telegram_chats.json"
    private val creds = "telegram_credentials.json"
    private val selection = "telegram_selection.json"
    private val warmName = "telegram_warm.json"
    private val messageSerializer = ListSerializer(StoredTelegramMessage.serializer())
    private val chatSerializer = ListSerializer(StoredChat.serializer())

    fun credentials(): TelegramCredentials? =
        store.read(creds, TelegramCredentials.serializer().nullable, null)

    fun saveCredentials(value: TelegramCredentials) = store.write(creds, TelegramCredentials.serializer(), value)

    fun chats(): List<StoredChat> = store.read(chats, chatSerializer, emptyList()).sortedByDescending { it.newestMessageMs }

    fun messages(): List<StoredTelegramMessage> = store.read(messages, messageSerializer, emptyList())

    fun messages(chatId: Long): List<StoredTelegramMessage> = messages().filter { it.chatId == chatId }

    fun messageCount(chatId: Long): Int = messages().count { it.chatId == chatId }

    /**
     * Which chats are allowed to reach the model and the search box (D-080).
     *
     * The owner picks a few conversations on purpose. Everything else is still *stored* if it was
     * fetched, but it never enters a prompt: a group with a thousand memes should not be part of the
     * assistant's idea of who this person is.
     */
    fun selectedChats(): Set<Long> =
        store.read(selection, ListSerializer(Long.serializer()), emptyList()).toSet()

    fun setSelected(chatId: Long, selected: Boolean) {
        val current = selectedChats().toMutableSet()
        if (selected) current.add(chatId) else current.remove(chatId)
        store.write(selection, ListSerializer(Long.serializer()), current.toList())
    }

    /**
     * Chats kept "warm" (D-094): the owner names a few people and their most recent lines are always part of
     * the assistant's context, without waiting for the question to share a word with them.
     *
     * A warm chat is necessarily a selected one — otherwise "always in context" and "never reaches a prompt"
     * would describe the same chat at the same time. Warming selects it.
     */
    fun warmChats(): Set<Long> =
        store.read(warmName, ListSerializer(Long.serializer()), emptyList()).toSet()

    fun setWarm(chatId: Long, warm: Boolean) {
        val current = warmChats().toMutableSet()
        if (warm) {
            current.add(chatId)
            setSelected(chatId, true)
        } else {
            current.remove(chatId)
        }
        store.write(warmName, ListSerializer(Long.serializer()), current.toList())
    }

    fun isWarm(chatId: Long): Boolean = chatId in warmChats()

    /** The chat list discovered through TDLib, independent of whether messages were fetched. */
    fun saveChats(list: List<StoredChat>) {
        val byId = chats().associateBy { it.id }.toMutableMap()
        for (chat in list) {
            val existing = byId[chat.id]
            byId[chat.id] = chat.copy(
                messageCount = existing?.messageCount ?: chat.messageCount,
                newestMessageMs = maxOf(existing?.newestMessageMs ?: 0, chat.newestMessageMs),
            )
        }
        store.write(chats, chatSerializer, byId.values.toList())
    }

    fun chat(chatId: Long): StoredChat? = chats().firstOrNull { it.id == chatId }

    private val lock = Any()

    /**
     * Idempotent merge keyed by `(chatId, id)` — in TDLib/Telegram, message IDs are unique *per chat*,
     * NOT per account (every supergroup/channel starts its own sequence at 1<<20). Also updates edited
     * text in place and preserves `newestMessageMs` when backfilling older pages.
     */
    fun merge(
        incoming: List<TelegramMessage>,
        chat: TelegramChat?,
        nowMs: Long,
        maxMessages: Int = 50_000,
        fullyBackfilled: Boolean? = null,
    ): Int = synchronized(lock) {
        val existing = messages().associateBy { it.chatId to it.id }.toMutableMap()
        var added = 0
        var changed = false
        for (message in incoming) {
            val key = message.chatId to message.id
            val prior = existing[key]
            if (prior != null) {
                if (message.edited && prior.text != message.text) {
                    existing[key] = prior.copy(
                        text = message.text,
                        language = app.karin.common.Bilingual.languageHint(message.text),
                        edited = true,
                        storedAtMs = nowMs,
                    )
                    changed = true
                }
                continue
            }
            added++
            changed = true
            existing[key] = StoredTelegramMessage(
                id = message.id,
                chatId = message.chatId,
                senderId = message.senderId,
                dateMs = message.dateMs,
                text = message.text,
                language = app.karin.common.Bilingual.languageHint(message.text),
                storedAtMs = nowMs,
                outgoing = message.outgoing,
                edited = message.edited,
            )
        }
        val merged = if (changed) {
            existing.values.sortedByDescending { it.dateMs }.take(maxMessages).also {
                store.write(messages, messageSerializer, it)
            }
        } else {
            existing.values.toList()
        }

        val targetChatId = chat?.id ?: incoming.firstOrNull()?.chatId
        if (targetChatId != null) {
            val currentChats = chats()
            val prev = currentChats.firstOrNull { it.id == targetChatId }
            val chatMessages = merged.filter { it.chatId == targetChatId }
            val newestMs = maxOf(
                prev?.newestMessageMs ?: 0L,
                incoming.maxOfOrNull { it.dateMs } ?: 0L,
            )
            val newestId = listOfNotNull(prev?.newestLoadedMsgId, chatMessages.maxOfOrNull { it.id }).maxOrNull()
            val oldestId = listOfNotNull(prev?.oldestLoadedMsgId, chatMessages.minOfOrNull { it.id }).minOrNull()
            val updatedChat = StoredChat(
                id = targetChatId,
                title = chat?.title?.ifBlank { prev?.title.orEmpty() } ?: prev?.title.orEmpty(),
                kind = chat?.kind?.name ?: prev?.kind ?: ChatKind.PRIVATE.name,
                newestMessageMs = newestMs,
                messageCount = chatMessages.size,
                newestLoadedMsgId = newestId,
                oldestLoadedMsgId = oldestId,
                fullyBackfilled = fullyBackfilled ?: prev?.fullyBackfilled ?: false,
                floodWaitUntilMs = prev?.floodWaitUntilMs,
            )
            store.write(chats, chatSerializer, currentChats.filterNot { it.id == targetChatId } + updatedChat)
        }
        return added
    }

    fun applyEdit(chatId: Long, messageId: Long, newText: String, nowMs: Long): Boolean = synchronized(lock) {
        val all = messages().toMutableList()
        val idx = all.indexOfFirst { it.chatId == chatId && it.id == messageId }
        if (idx < 0) return false
        all[idx] = all[idx].copy(
            text = newText,
            language = app.karin.common.Bilingual.languageHint(newText),
            edited = true,
            storedAtMs = nowMs,
        )
        store.write(messages, messageSerializer, all)
        return true
    }

    fun deleteMessages(chatId: Long, messageIds: Set<Long>): Int = synchronized(lock) {
        if (messageIds.isEmpty()) return 0
        val all = messages()
        val kept = all.filterNot { it.chatId == chatId && it.id in messageIds }
        val removed = all.size - kept.size
        if (removed > 0) store.write(messages, messageSerializer, kept)
        return removed
    }

    fun clear() = synchronized(lock) {
        store.write(messages, messageSerializer, emptyList())
        store.write(chats, chatSerializer, emptyList())
        store.write(selection, ListSerializer(Long.serializer()), emptyList<Long>())
        store.write(warmName, ListSerializer(Long.serializer()), emptyList<Long>())
    }
}

/** Exposed for the UI so it can show "group"/"channel" without depending on the enum spelling. */
fun ChatKind.label(): String = name.lowercase()

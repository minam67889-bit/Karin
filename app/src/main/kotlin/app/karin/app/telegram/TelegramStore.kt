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
)

@Serializable
data class StoredChat(
    val id: Long,
    val title: String,
    val kind: String,
    val newestMessageMs: Long = 0,
    val messageCount: Int = 0,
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

    /**
     * Idempotent merge: a message id is unique per account, so re-syncing the same slice must not
     * duplicate it. Keeps the store bounded by [maxMessages], oldest first to be dropped.
     */
    fun merge(incoming: List<TelegramMessage>, chat: TelegramChat?, nowMs: Long, maxMessages: Int = 50_000): Int {
        val existing = messages().associateBy { it.id }.toMutableMap()
        var added = 0
        for (message in incoming) {
            if (existing.containsKey(message.id)) continue
            added++
            existing[message.id] = StoredTelegramMessage(
                id = message.id,
                chatId = message.chatId,
                senderId = message.senderId,
                dateMs = message.dateMs,
                text = message.text,
                language = app.karin.common.Bilingual.languageHint(message.text),
                storedAtMs = nowMs,
                outgoing = message.outgoing,
            )
        }
        val merged = existing.values.sortedByDescending { it.dateMs }.take(maxMessages)
        store.write(messages, messageSerializer, merged)

        if (chat != null) {
            val updated = chats().filterNot { it.id == chat.id } + StoredChat(
                id = chat.id,
                title = chat.title,
                kind = chat.kind.name,
                newestMessageMs = incoming.maxOfOrNull { it.dateMs } ?: 0,
                messageCount = merged.count { it.chatId == chat.id },
            )
            store.write(chats, chatSerializer, updated)
        }
        return added
    }

    fun clear() {
        store.write(messages, messageSerializer, emptyList())
        store.write(chats, chatSerializer, emptyList())
        store.write(selection, ListSerializer(Long.serializer()), emptyList<Long>())
    }
}

/** Exposed for the UI so it can show "group"/"channel" without depending on the enum spelling. */
fun ChatKind.label(): String = name.lowercase()

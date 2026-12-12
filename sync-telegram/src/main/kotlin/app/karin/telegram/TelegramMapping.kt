package app.karin.telegram

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * TDLib objects → the small shapes Karin actually stores. Pure functions over JSON so the mapping is
 * testable with recorded payloads, and so a TDLib upgrade that renames a field fails a test instead
 * of silently producing empty messages.
 *
 * What is kept: identity (chat, message, sender), time, and the text. What is dropped on purpose:
 * formatting entities, reactions, forwards and media bytes — the memory needs words, not furniture.
 */
public data class TelegramMessage(
    val id: Long,
    val chatId: Long,
    val senderId: Long?,
    val dateMs: Long,
    val text: String,
    val edited: Boolean = false,
    /** True when the owner wrote it. Without this the UI cannot draw a conversation like one. */
    val outgoing: Boolean = false,
)

public data class TelegramChat(
    val id: Long,
    val title: String,
    val kind: ChatKind,
)

public object TelegramMapping {

    private val json = Json { ignoreUnknownKeys = true }

    private fun obj(raw: String): JsonObject? = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()

    public fun chatKindOf(type: String, isChannel: Boolean = false): ChatKind = when (type) {
        "chatTypePrivate" -> ChatKind.PRIVATE
        "chatTypeBasicGroup" -> ChatKind.GROUP
        "chatTypeSupergroup" -> if (isChannel) ChatKind.CHANNEL else ChatKind.SUPERGROUP
        "chatTypeSecret" -> ChatKind.PRIVATE
        else -> ChatKind.CHANNEL
    }

    /**
     * `updateNewMessage` → message, or null for anything without words (service messages, stickers,
     * calls). A sticker with no caption is not memory.
     */
    public fun fromUpdate(raw: String): TelegramMessage? {
        val root = obj(raw) ?: return null
        if (root["@type"]?.jsonPrimitive?.content != "updateNewMessage") return null
        return message(root["message"]?.jsonObject ?: return null)
    }

    /** A `getChatHistory` response (`@type = messages`), oldest last — the order TDLib returns. */
    public fun fromHistoryPage(raw: String): List<TelegramMessage> {
        val root = obj(raw) ?: return emptyList()
        val array = root["messages"]?.jsonArray ?: return emptyList()
        return array.mapNotNull { runCatching { message(it.jsonObject) }.getOrNull() }
    }

    public fun chatFrom(raw: String): TelegramChat? {
        val root = obj(raw) ?: return null
        val typeObj = root["type"]?.jsonObject ?: return null
        val type = typeObj["@type"]?.jsonPrimitive?.content ?: return null
        val isChannel = typeObj["is_channel"]?.jsonPrimitive?.booleanOrNull ?: false
        return TelegramChat(
            id = root["id"]?.jsonPrimitive?.longOrNull ?: return null,
            title = root["title"]?.jsonPrimitive?.content ?: "",
            kind = chatKindOf(type, isChannel),
        )
    }

    /** Extracts `(chatId, messageId, newText)` from `updateMessageContent`, or null if non-text. */
    public fun editFromUpdate(raw: String): Triple<Long, Long, String>? {
        val root = obj(raw) ?: return null
        if (root["@type"]?.jsonPrimitive?.content != "updateMessageContent") return null
        val chatId = root["chat_id"]?.jsonPrimitive?.longOrNull ?: return null
        val messageId = root["message_id"]?.jsonPrimitive?.longOrNull ?: return null
        val text = textOf(root["new_content"]?.jsonObject ?: return null) ?: return null
        return Triple(chatId, messageId, text)
    }

    private fun message(message: JsonObject): TelegramMessage? {
        val content = message["content"]?.jsonObject ?: return null
        val text = textOf(content) ?: return null
        val id = message["id"]?.jsonPrimitive?.longOrNull ?: return null
        val chatId = message["chat_id"]?.jsonPrimitive?.longOrNull ?: return null
        val seconds = message["date"]?.jsonPrimitive?.longOrNull ?: 0L
        val senderObj = message["sender_id"]?.jsonObject
        val sender = senderObj?.get("user_id")?.jsonPrimitive?.longOrNull
            ?: senderObj?.get("chat_id")?.jsonPrimitive?.longOrNull
        val editDate = message["edit_date"]?.jsonPrimitive?.longOrNull ?: 0L
        return TelegramMessage(
            id = id,
            chatId = chatId,
            senderId = sender,
            dateMs = seconds * 1000,
            text = text,
            edited = editDate > 0L,
            outgoing = message["is_outgoing"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    private fun textOf(content: JsonObject): String? = when (content["@type"]?.jsonPrimitive?.content) {
        "messageText" -> content["text"]?.jsonObject?.get("text")?.jsonPrimitive?.content
        "messagePhoto", "messageDocument", "messageVideo", "messageAudio", "messageVoiceNote" ->
            content["caption"]?.jsonObject?.get("text")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        else -> null
    }
}

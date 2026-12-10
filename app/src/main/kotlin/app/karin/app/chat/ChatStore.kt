package app.karin.app.chat

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class StoredMessage(
    val id: String,
    val role: String,          // "user" | "assistant"
    val text: String,
    val atMs: Long,
    val completionTokens: Int = 0,
    val tokensPerSecond: Double = 0.0,
)

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val modelId: String? = null,
    val template: String = "CHATML",
    val messages: List<StoredMessage> = emptyList(),
    val createdAt: Long,
    val updatedAt: Long,
)

/** Conversations, encrypted on disk (D-053). Newest first. */
class ChatStore(private val store: EncryptedJson) {
    private val serializer = ListSerializer(Conversation.serializer())
    private val name = "conversations.json"

    fun list(): List<Conversation> = store.read(name, serializer, emptyList()).sortedByDescending { it.updatedAt }

    fun get(id: String): Conversation? = list().firstOrNull { it.id == id }

    fun save(conversation: Conversation) {
        val all = list().filterNot { it.id == conversation.id } + conversation
        store.write(name, serializer, all.sortedByDescending { it.updatedAt }.take(MAX_CONVERSATIONS))
    }

    fun delete(id: String) {
        store.write(name, serializer, list().filterNot { it.id == id })
    }

    private companion object {
        /** Keeps the single JSON document bounded; older conversations are rotated out. */
        const val MAX_CONVERSATIONS = 200
    }
}

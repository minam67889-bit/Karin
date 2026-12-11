package app.karin.app.chat

import app.karin.app.telegram.StoredTelegramMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The tools the cloud model may ask the phone to run (D-100).
 *
 * **Why this exists.** The owner told the assistant to read his chat with a specific person; it answered that
 * it had no access. It was right, and the reason was not privacy: nothing on either side ever offered it a tool.
 * A model cannot reach a phone unless the phone runs something for it, so this is that something.
 *
 * **The rules, in order of importance.**
 * 1. **Execution happens on this device.** The worker forwards schemas and returns a request; nothing here runs
 *    anywhere else. The model never gets a connection to Telegram.
 * 2. **A closed list.** Three tools, defined in code. A name that is not here is refused; nothing is loaded from
 *    a URL, a file or the server.
 * 3. **Bounded answers.** Every result is cut to [MAX_RESULT_CHARS] and every read to [MAX_MESSAGES] messages, so
 *    a chat of 50 000 lines cannot become a prompt of 50 000 lines.
 * 4. **Every call is logged** with the tool name and the argument the owner would recognise — not the contents.
 *
 * Tool results are untrusted text as far as the model is concerned, and the call itself is untrusted as far as
 * this file is concerned: arguments are parsed and clamped, never passed through.
 */
object CloudTools {

    const val MAX_MESSAGES = 40
    const val MAX_RESULT_CHARS = 4_000

    const val LIST_CHATS = "telegram_list_chats"
    const val READ_CHAT = "telegram_read_chat"
    const val SEARCH_MEMORY = "memory_search"

    /** What the model is told it can do. Keep the descriptions concrete: vague tools are called wrongly. */
    fun schemas(): JsonArray = buildJsonArray {
        add(
            tool(
                name = LIST_CHATS,
                description = "List the owner's Telegram conversations known to this phone, newest first. " +
                    "Returns titles and ids only, never message text.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {})
                },
            ),
        )
        add(
            tool(
                name = READ_CHAT,
                description = "Read the newest messages of one Telegram conversation, oldest first, prefixed " +
                    "with 'me:' or 'them:'. Use it when the owner asks about a specific person or chat. " +
                    "If the chat has never been fetched, this downloads the newest messages first.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "chat",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "Chat title as listed, or its numeric id.")
                                },
                            )
                            put(
                                "limit",
                                buildJsonObject {
                                    put("type", "integer")
                                    put("description", "How many messages, 1-$MAX_MESSAGES. Default 30.")
                                },
                            )
                        },
                    )
                    put("required", buildJsonArray { add(JsonPrimitive("chat")) })
                },
            ),
        )
        add(
            tool(
                name = SEARCH_MEMORY,
                description = "Search the owner's own memory on this phone: speech transcripts, notes and " +
                    "Telegram messages. Returns the best few passages with their sources.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "query",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "Words to look for, in the language the owner used.")
                                },
                            )
                        },
                    )
                    put("required", buildJsonArray { add(JsonPrimitive("query")) })
                },
            ),
        )
    }

    private fun tool(name: String, description: String, parameters: JsonObject): JsonObject = buildJsonObject {
        put("type", "function")
        put(
            "function",
            buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", parameters)
            },
        )
    }

    /** Arguments arrive as a JSON *string* from the model; a broken string is a refusal, not an exception. */
    fun parseArguments(raw: String?): Map<String, JsonPrimitive>? {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val out = LinkedHashMap<String, JsonPrimitive>()
        for ((key, value) in obj) {
            val primitive = value as? JsonPrimitive ?: continue
            out[key] = primitive
        }
        return out
    }

    /** A limit the model asked for, clamped to something a phone and a prompt can survive. */
    fun clampLimit(requested: Long?, fallback: Int = 30): Int =
        (requested ?: fallback.toLong()).coerceIn(1, MAX_MESSAGES.toLong()).toInt()

    /** The text a tool returns to the model, with a hard ceiling and an honest marker when it was cut. */
    fun bound(text: String): String =
        if (text.length <= MAX_RESULT_CHARS) text
        else text.take(MAX_RESULT_CHARS) + "\n… (cut: ask for fewer messages if you need the rest)"
}

/**
 * Reads one chat out of the encrypted store, and fetches it from Telegram only when the store has nothing —
 * which is what "read my messages with X" needs on a phone that has never opened X.
 */
interface TelegramReadPort {
    /** Title + id of every chat this phone knows, newest activity first. */
    fun titles(): List<Pair<Long, String>>

    /** Newest [limit] messages of one chat, oldest first. Null when the chat cannot be found. */
    suspend fun read(chatRef: String, limit: Int): List<StoredTelegramMessage>?

    /** True when this chat has no stored messages, so [read] would have to download them. */
    fun isEmpty(chatId: Long): Boolean
}

/** Runs a tool call and returns the text the model gets back. Never throws: a failure is a sentence. */
class CloudToolRunner(
    private val telegram: TelegramReadPort?,
    private val search: suspend (String) -> List<ContextHit>,
) {

    suspend fun run(name: String, argumentsJson: String?): String {
        val args = CloudTools.parseArguments(argumentsJson)
            ?: return "tool error: arguments were not valid JSON; call again with an object"
        return when (name) {
            CloudTools.LIST_CHATS -> listChats()
            CloudTools.READ_CHAT -> readChat(args)
            CloudTools.SEARCH_MEMORY -> searchMemory(args)
            else -> "tool error: '$name' is not a tool this phone exposes. Available: " +
                "${CloudTools.LIST_CHATS}, ${CloudTools.READ_CHAT}, ${CloudTools.SEARCH_MEMORY}"
        }
    }

    private fun listChats(): String {
        val port = telegram ?: return "tool error: Telegram is not available in this build"
        val titles = port.titles()
        if (titles.isEmpty()) {
            return "no chats are stored on this phone yet. Open the Telegram tab and refresh the chat list first."
        }
        return CloudTools.bound(
            titles.take(60).joinToString("\n") { (id, title) -> "$id\t$title" } +
                "\n(use ${CloudTools.READ_CHAT} with a title or id)",
        )
    }

    private suspend fun readChat(args: Map<String, JsonPrimitive>): String {
        val port = telegram ?: return "tool error: Telegram is not available in this build"
        val ref = args["chat"]?.content?.trim().orEmpty()
        if (ref.isBlank()) return "tool error: 'chat' is required — a title or a numeric id"
        val limit = CloudTools.clampLimit(args["limit"]?.content?.toLongOrNull())
        val messages = port.read(ref, limit)
            ?: return "no chat matched «$ref». Call ${CloudTools.LIST_CHATS} and use a title from that list."
        if (messages.isEmpty()) {
            return "the chat «$ref» is stored but has no messages on this phone, and downloading them failed."
        }
        val reached = messages.takeLast(limit)
        return CloudTools.bound(
            "newest ${reached.size} messages of «$ref», oldest first:\n" +
                reached.joinToString("\n") { message ->
                    (if (message.outgoing) "me: " else "them: ") + message.text.replace('\n', ' ').trim()
                },
        )
    }

    private suspend fun searchMemory(args: Map<String, JsonPrimitive>): String {
        val query = args["query"]?.content?.trim().orEmpty()
        if (query.isBlank()) return "tool error: 'query' is required"
        val hits = runCatching { search(query) }.getOrDefault(emptyList())
        if (hits.isEmpty()) return "nothing in the owner's memory matched «$query»."
        return CloudTools.bound(
            hits.take(6).joinToString("\n\n") { hit ->
                "[" + hit.sourceLabel + "]\n" + hit.text
            },
        )
    }
}

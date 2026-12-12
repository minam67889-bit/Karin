package app.karin.app.chat

import app.karin.app.telegram.StoredTelegramMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The tools the cloud model may ask the phone to run (D-100, D-101).
 *
 * **Why this exists.** The owner told the assistant to read his chat with a specific person; it answered that
 * it had no access. It was right, and the reason was not privacy: nothing on either side ever offered it a tool.
 * A model cannot reach a phone unless the phone runs something for it, so this is that something.
 *
 * **The rules, in order of importance.**
 * 1. **Execution happens on this device.** The worker forwards schemas and returns a request; nothing here runs
 *    anywhere else. The model never gets a connection to Telegram.
 * 2. **A closed list, described by itself.** Every tool is declared once in [catalogue]; the JSON schemas, the
 *    help text and the dispatch all come from that one list, so they cannot drift apart when a tool is added.
 *    `karin_help` exists because a model with six tools and a long conversation forgets what the fifth one
 *    takes — and a wrong guess costs a round trip and looks like "I can't".
 * 3. **Bounded answers.** Reads are capped ([MAX_MESSAGES]), results are cut ([MAX_RESULT_CHARS]) with a cursor
 *    so a 50 000-line chat is read a page at a time instead of becoming a 50 000-line prompt.
 * 4. **Every call is logged** with the tool name and the argument the owner would recognise — not the contents.
 */
object CloudTools {

    const val MAX_MESSAGES = 60
    const val MAX_RESULT_CHARS = 6_000
    const val MAX_CHATS_LISTED = 80

    const val HELP = "karin_help"
    const val LIST_CHATS = "telegram_list_chats"
    const val USER_INFO = "telegram_user_info"
    const val READ_CHAT = "telegram_read_chat"
    const val SEARCH_MESSAGES = "telegram_search_messages"
    const val SEARCH_MEMORY = "memory_search"

    /** One tool, declared once. Schemas, help and dispatch are all generated from these. */
    private data class ToolDef(
        val name: String,
        val summary: String,
        val parameters: JsonObject,
        val example: String,
    )

    private fun text(description: String) = buildJsonObject {
        put("type", "string")
        put("description", description)
    }

    private fun integer(description: String) = buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

    private fun schema(required: List<String>, properties: JsonObject): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", properties)
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    private val catalogue: List<ToolDef> = listOf(
        ToolDef(
            name = HELP,
            summary = "List every tool this phone offers, with its arguments, limits and an example. Call this " +
                "when you are unsure what you can do, or after a tool refused your arguments.",
            parameters = schema(emptyList(), buildJsonObject { put("tool", text("Optional: one tool name to describe in full.")) }),
            example = """{"tool":"telegram_read_chat"}""",
        ),
        ToolDef(
            name = LIST_CHATS,
            summary = "List the owner's Telegram conversations on this phone, newest activity first: id, title " +
                "and how many messages are stored. Titles only — never message text.",
            parameters = schema(
                emptyList(),
                buildJsonObject {
                    put("query", text("Optional words to filter titles, e.g. 'Ali' or 'کار'."))
                    put("limit", integer("How many chats, 1-$MAX_CHATS_LISTED. Default 30."))
                },
            ),
            example = """{"query":"Ali"}""",
        ),
        ToolDef(
            name = USER_INFO,
            summary = "Describe one conversation: its id, title, type, how many messages are stored here, the " +
                "first and last date, and — for groups — who writes in it (numeric sender ids with counts). " +
                "Use it before filtering a group by person.",
            parameters = schema(
                listOf("chat"),
                buildJsonObject { put("chat", text("Chat title, or its numeric id.")) },
            ),
            example = """{"chat":"Project XHTTP"}""",
        ),
        ToolDef(
            name = READ_CHAT,
            summary = "Read messages of one conversation, oldest first, each prefixed 'me:' or 'them:'. Filter " +
                "with from:\"me\" to read only the owner's own messages, or from:<sender id> for one person in " +
                "a group. Long chats are paged: if the answer ends with an 'older messages' line, call again " +
                "with before set to the id it gives. Never loop more than a few pages.",
            parameters = schema(
                listOf("chat"),
                buildJsonObject {
                    put("chat", text("Chat title, or its numeric id."))
                    put("limit", integer("How many messages, 1-$MAX_MESSAGES. Default 30."))
                    put("from", text("Optional filter: \"me\" or a numeric sender id from telegram_user_info."))
                    put("before", integer("Optional message id: only messages older than this one."))
                },
            ),
            example = """{"chat":"Project XHTTP","from":"me","limit":20}""",
        ),
        ToolDef(
            name = SEARCH_MESSAGES,
            summary = "Search the text of stored Telegram messages, in one chat or across all of them. Returns " +
                "the chat title, who spoke and the matching line.",
            parameters = schema(
                listOf("query"),
                buildJsonObject {
                    put("query", text("Words to look for, in the owner's language."))
                    put("chat", text("Optional: restrict to one chat (title or id)."))
                    put("limit", integer("How many matches, 1-40. Default 10."))
                },
            ),
            example = """{"query":"قرارداد","chat":"کار"}""",
        ),
        ToolDef(
            name = SEARCH_MEMORY,
            summary = "Search everything else the owner's phone remembers: speech transcripts, notes he wrote and " +
                "stored Telegram lines, ranked. Returns the best few passages with their sources.",
            parameters = schema(
                listOf("query"),
                buildJsonObject {
                    put("query", text("Words to look for, in the owner's language."))
                },
            ),
            example = """{"query":"امضا نکردم"}""",
        ),
    )

    fun schemas(): JsonArray = buildJsonArray {
        catalogue.forEach { def ->
            add(
                buildJsonObject {
                    put("type", "function")
                    put(
                        "function",
                        buildJsonObject {
                            put("name", def.name)
                            put("description", def.summary)
                            put("parameters", def.parameters)
                        },
                    )
                },
            )
        }
    }

    /** The help text itself — generated from the same list the schemas are, so it cannot describe a tool that
     *  does not exist or miss one that does. */
    fun helpText(only: String? = null): String {
        val wanted = only?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val defs = if (wanted == null) catalogue else catalogue.filter { it.name.lowercase() == wanted }
        if (defs.isEmpty()) {
            return "no tool named «$only». Available: " + catalogue.joinToString(", ") { it.name } +
                "\n\n" + helpText(null)
        }
        return buildString {
            append("Tools this phone offers (executed here, never on the server). Read-only: nothing is sent, ")
            append("deleted or changed.\n")
            append("Limits: at most $MAX_MESSAGES messages per read, results cut at $MAX_RESULT_CHARS ")
            append("characters with a cursor to continue.\n")
            for (def in defs) {
                append("\n● ").append(def.name).append('\n')
                append("  what: ").append(def.summary).append('\n')
                append("  args: ").append(describeArgs(def.parameters)).append('\n')
                append("  example: ").append(def.example).append('\n')
            }
        }.trim()
    }

    private fun describeArgs(parameters: JsonObject): String {
        val properties = parameters["properties"] as? JsonObject ?: return "none"
        if (properties.isEmpty()) return "none"
        val required = (parameters["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
            ?.toSet().orEmpty()
        return properties.entries.joinToString(", ") { (key, value) ->
            val type = ((value as? JsonObject)?.get("type") as? JsonPrimitive)?.content ?: "any"
            key + ":" + type + if (key in required) "" else "?"
        }
    }

    /** Arguments arrive as a JSON *string* from the model; a broken string is a refusal, not an exception. */
    fun parseArguments(raw: String?): Map<String, JsonPrimitive>? {
        if (raw.isNullOrBlank()) return emptyMap()
        // Strip accidental markdown fences and unwrap double-encoded JSON strings produced by some LLMs.
        var cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val first = runCatching { Json.parseToJsonElement(cleaned) }.getOrNull() ?: return null
        val obj = when (first) {
            is JsonObject -> first
            is JsonPrimitive -> if (first.isString) {
                runCatching { Json.parseToJsonElement(first.content).jsonObject }.getOrNull()
            } else null
            else -> null
        } ?: return null
        val out = LinkedHashMap<String, JsonPrimitive>()
        for ((key, value) in obj) {
            // JsonNull is a JsonPrimitive whose .content is the literal string "null" — skip it!
            if (value is kotlinx.serialization.json.JsonNull) continue
            val primitive = value as? JsonPrimitive ?: continue
            out[key.trim()] = primitive
        }
        return out
    }

    /** A limit the model asked for, clamped to something a phone and a prompt can survive. */
    fun clampLimit(requested: Long?, fallback: Int = 30, max: Int = MAX_MESSAGES): Int =
        (requested ?: fallback.toLong()).coerceIn(1, max.toLong()).toInt()

    /** The text a tool returns to the model, with a hard ceiling and an honest marker when it was cut. */
    fun bound(text: String): String =
        if (text.length <= MAX_RESULT_CHARS) text
        else text.take(MAX_RESULT_CHARS) + "\n… (cut: ask for fewer messages if you need the rest)"

    fun clock(ms: Long): String =
        if (ms <= 0) "?" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}

/**
 * Reads Telegram for the assistant: titles, one chat's metadata, pages of messages, and text search — always out
 * of the encrypted store, with one bounded download when a chat has never been opened.
 */
interface TelegramReadPort {
    data class ToolChat(val id: Long, val title: String, val kind: String)

    /** Newest activity first, as the chat list shows them. */
    fun chats(): List<ToolChat>

    /** How many messages of this chat are on the phone right now. */
    fun stored(chatId: Long): Int

    /**
     * One page of a chat: newest [limit] messages (or before [beforeId]), optionally only the owner's own or only
     * one sender's. [download] allows a bounded fetch when the store is empty.
     */
    suspend fun page(
        chatId: Long,
        limit: Int,
        beforeId: Long?,
        fromSelf: Boolean?,
        fromSender: Long?,
        download: Boolean,
    ): List<StoredTelegramMessage>

    /** Text matches, newest first, across one chat or all of them. */
    fun search(query: String, chatId: Long?, limit: Int): List<Pair<TelegramReadPort.ToolChat, StoredTelegramMessage>>
}

/** Runs a tool call and returns the text the model gets back. Never throws: a failure is a sentence. */
class CloudToolRunner(
    private val telegram: TelegramReadPort?,
    private val search: suspend (String) -> List<ContextHit>,
) {

    suspend fun run(name: String, argumentsJson: String?): String {
        val args = CloudTools.parseArguments(argumentsJson)
            ?: return "tool error: arguments were not valid JSON. Call ${CloudTools.HELP} for the shape."
        return runCatching {
            when (name) {
                CloudTools.HELP -> CloudTools.helpText(args["tool"]?.content)
                CloudTools.LIST_CHATS -> listChats(args)
                CloudTools.USER_INFO -> userInfo(args)
                CloudTools.READ_CHAT -> readChat(args)
                CloudTools.SEARCH_MESSAGES -> searchMessages(args)
                CloudTools.SEARCH_MEMORY -> searchMemory(args)
                else -> "tool error: '$name' is not a tool this phone exposes.\n\n" + CloudTools.helpText(null)
            }
        }.getOrElse { failure ->
            app.karin.app.diagnostic.DiagnosticLog.error("TOOLS", "tool failed", failure, "name" to name)
            "tool error: $name failed (${failure.message ?: failure::class.simpleName})."
        }
    }

    private fun resolve(ref: String): TelegramReadPort.ToolChat? {
        val port = telegram ?: return null
        val clean = ref.trim()
        if (clean.isBlank()) return null
        val chats = port.chats()
        val norm = app.karin.common.FarsiNormalizer.normalize(clean)
        return clean.toLongOrNull()?.let { id -> chats.firstOrNull { it.id == id } }
            ?: chats.firstOrNull { app.karin.common.FarsiNormalizer.normalize(it.title) == norm }
            ?: chats.filter { app.karin.common.FarsiNormalizer.normalize(it.title).contains(norm) }
                .minByOrNull { it.title.length }
    }

    private fun listChats(args: Map<String, JsonPrimitive>): String {
        val port = telegram ?: return "tool error: Telegram is not available in this build"
        val query = args["query"]?.content?.trim().orEmpty()
        val limit = CloudTools.clampLimit(args["limit"]?.content?.toLongOrNull(), fallback = 30, max = CloudTools.MAX_CHATS_LISTED)
        val all = port.chats()
        if (all.isEmpty()) {
            return "no chats are available to the assistant: either the Telegram tab has never loaded the chat list, " +
                "or the owner has selected chats and none of them are stored here. Ask him to open Telegram and " +
                "refresh the list (or select a chat)."
        }
        val matching = if (query.isBlank()) all else all.filter { it.title.contains(query, ignoreCase = true) }
        if (matching.isEmpty()) {
            return "none of the ${all.size} stored chats match «$query»."
        }
        return CloudTools.bound(
            matching.take(limit).joinToString("\n") { chat ->
                "${chat.id}\t${chat.kind}\t${chat.title}\t${port.stored(chat.id)} stored"
            } + "\n(use ${CloudTools.READ_CHAT} with a title or id)",
        )
    }

    private suspend fun userInfo(args: Map<String, JsonPrimitive>): String {
        val port = telegram ?: return "tool error: Telegram is not available in this build"
        val ref = args["chat"]?.content?.trim().orEmpty()
        if (ref.isBlank()) return "tool error: 'chat' is required — call ${CloudTools.LIST_CHATS} first"
        val chat = resolve(ref) ?: return "no chat matched «$ref». Call ${CloudTools.LIST_CHATS}."
        // Bounded: the newest 200 lines are enough to describe who writes in a chat, and it is one store read.
        val page = port.page(chat.id, 200, null, null, null, download = false)
        return CloudTools.bound(
            buildString {
                append("chat: ${chat.title}\n")
                append("id: ${chat.id}\n")
                append("type: ${chat.kind}\n")
                append("messages on this phone: ${port.stored(chat.id)}\n")
                if (page.isNotEmpty()) {
                    append("first: ${CloudTools.clock(page.first().dateMs)}\n")
                    append("last: ${CloudTools.clock(page.last().dateMs)}\n")
                }
                val bySender = page.filter { it.senderId != null }
                    .groupingBy { it.senderId!! }.eachCount().toList().sortedByDescending { it.second }
                if (bySender.isNotEmpty()) {
                    append("who writes here (sender id × messages):\n")
                    bySender.take(10).forEach { (sender, count) ->
                        append("  ").append(sender).append(" × ").append(count).append('\n')
                    }
                    append("use read_chat with from:<sender id> to read only that person.\n")
                }
            },
        )
    }

    private suspend fun readChat(args: Map<String, JsonPrimitive>): String {
        val port = telegram ?: return "tool error: Telegram is not available in this build"
        val ref = args["chat"]?.content?.trim().orEmpty()
        if (ref.isBlank()) return "tool error: 'chat' is required — call ${CloudTools.LIST_CHATS} first"
        val chat = resolve(ref) ?: return "no chat matched «$ref». Call ${CloudTools.LIST_CHATS} and use a title from that list."
        val limit = CloudTools.clampLimit(args["limit"]?.content?.toLongOrNull())
        val before = args["before"]?.content?.toLongOrNull()?.takeIf { it > 0 }
        val from = args["from"]?.content?.trim()?.takeIf { it.isNotBlank() }
        val fromSelf = from?.let { it.equals("me", true) || it == "خودم" }
        val fromSender = from?.toLongOrNull()

        val messages = port.page(
            chatId = chat.id,
            limit = limit,
            beforeId = before,
            fromSelf = if (fromSelf == true) true else null,
            fromSender = fromSender,
            download = port.stored(chat.id) == 0,
        )
        if (messages.isEmpty()) {
            val why = when {
                fromSelf == true -> "no messages from the owner in «${chat.title}» on this phone"
                fromSender != null -> "no messages from sender $fromSender in «${chat.title}»"
                before != null -> "nothing older than message $before in «${chat.title}»"
                else -> "«${chat.title}» has no stored messages and downloading them failed"
            }
            return why + "\n(call ${CloudTools.USER_INFO} to see who writes there)"
        }

        val header = buildString {
            append("«${chat.title}» — ${messages.size} message(s)")
            if (fromSelf == true) append(", only the owner's")
            if (fromSender != null) append(", only sender $fromSender")
            append(", oldest first:\n")
        }
        var body = buildString {
            for (message in messages) {
                append(if (message.outgoing) "me: " else "them: ")
                append(message.text.replace('\n', ' ').trim())
                append("  [id ").append(message.id).append("]\n")
            }
        }
        // Long transcripts are trimmed from the old end, never the new one: the newest lines are the ones the
        // question is about, and the cursor lets the model ask for the rest deliberately (D-101).
        var dropped = false
        while (header.length + body.length > CloudTools.MAX_RESULT_CHARS && body.contains('\n')) {
            body = body.substringAfter('\n')
            dropped = true
        }
        // The oldest message still visible is the cursor: page before it to reach older lines.
        val oldestKept = messages.firstOrNull { body.contains("[id ${it.id}]") }?.id
        val cursor = if (oldestKept != null && (dropped || port.stored(chat.id) > messages.size)) {
            "\n… older messages exist — call ${CloudTools.READ_CHAT} again with before=$oldestKept" +
                (if (fromSelf == true) " and from=\"me\"" else "") + " to continue"
        } else {
            ""
        }
        return header + body + cursor
    }

    private suspend fun searchMessages(args: Map<String, JsonPrimitive>): String {
        val port = telegram ?: return "tool error: Telegram is not available in this build"
        val query = args["query"]?.content?.trim().orEmpty()
        if (query.isBlank()) return "tool error: 'query' is required"
        val chat = args["chat"]?.content?.trim()?.takeIf { it.isNotBlank() }?.let { ref ->
            resolve(ref) ?: return "no chat matched «$ref». Call ${CloudTools.LIST_CHATS}, or omit 'chat' to search all."
        }
        val limit = CloudTools.clampLimit(args["limit"]?.content?.toLongOrNull(), fallback = 10, max = 40)
        val hits = port.search(query, chat?.id, limit)
        if (hits.isEmpty()) {
            return "no stored message matched «$query»" + (chat?.let { " in «${it.title}»" } ?: " in any chat") + "."
        }
        return CloudTools.bound(
            hits.joinToString("\n") { (hitChat, message) ->
                "[${hitChat.title}] " + (if (message.outgoing) "me: " else "them: ") +
                    message.text.replace('\n', ' ').trim().take(240) + "  [id ${message.id}]"
            },
        )
    }

    private suspend fun searchMemory(args: Map<String, JsonPrimitive>): String {
        val query = args["query"]?.content?.trim().orEmpty()
        if (query.isBlank()) return "tool error: 'query' is required"
        val hits = runCatching { search(query) }.getOrDefault(emptyList())
        if (hits.isEmpty()) return "nothing in the owner's memory matched «$query»."
        return CloudTools.bound(hits.take(6).joinToString("\n\n") { "[" + it.sourceLabel + "]\n" + it.text })
    }

}

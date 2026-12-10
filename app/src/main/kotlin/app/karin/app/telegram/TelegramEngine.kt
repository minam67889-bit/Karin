package app.karin.app.telegram

import app.karin.telegram.AuthState
import app.karin.telegram.AuthStep
import app.karin.telegram.TdRequests
import app.karin.telegram.TelegramAuth
import app.karin.telegram.TelegramChat
import app.karin.telegram.TelegramMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File

/**
 * Drives the TDLib client through login and sync (docs/TELEGRAM_INTEGRATION.md §3–§4).
 *
 * The class deliberately keeps *no* secrets in fields that outlive a call: the API hash and the
 * password are handed to TDLib and dropped. What the app keeps is the encrypted credential record the
 * user typed, plus the messages — and the messages are stored by [TelegramStore] under the data key.
 *
 * If libtdjson is not linked, [available] is false and every entry point says so instead of pretending
 * to sync. A silent no-op here would look exactly like "your account has no messages".
 */
class TelegramEngine(
    private val store: TelegramStore,
    private val filesDir: File,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var client: TdClient? = null
    private var authJob: Job? = null

    private val _auth = MutableStateFlow(AuthState(step = AuthStep.NEED_PARAMETERS))
    val auth: StateFlow<AuthState> = _auth.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messageCount = MutableStateFlow(store.messages().size)
    val messageCount: StateFlow<Int> = _messageCount.asStateFlow()

    val available: Boolean get() = TdJson.available

    private fun log(line: String) = _log.update { (it + line).takeLast(60) }

    /** Starts TDLib and walks the authorization handshake as far as it can without the user. */
    fun connect(apiId: Int, apiHash: String) {
        if (!available) {
            log("TDLib is not part of this build (stub). Nothing can be synced.")
            return
        }
        if (client != null) return
        store.saveCredentials(TelegramCredentials(apiId, apiHash))
        val opened = TdClient.open() ?: run {
            log("could not create a TDLib client")
            return
        }
        client = opened
        authJob = scope.launch {
            opened.updates.collect { update -> handleUpdate(update) }
        }
        log("TDLib started")
    }

    private suspend fun handleUpdate(update: JsonObject) {
        when (update["@type"]?.jsonPrimitive?.content) {
            "updateAuthorizationState" -> {
                val stateName = update["authorization_state"]?.jsonObject?.get("@type")?.jsonPrimitive?.content
                _auth.value = TelegramAuth.reduce(_auth.value, stateName)
                when (_auth.value.step) {
                    AuthStep.NEED_PARAMETERS -> {
                        val credentials = store.credentials()
                        if (credentials == null) {
                            log("no API credentials stored")
                        } else {
                            val request = TdRequests.setTdlibParameters(
                                apiId = credentials.apiId,
                                apiHash = credentials.apiHash,
                                databaseDirectory = File(filesDir, "td/db").apply { mkdirs() }.absolutePath,
                                filesDirectory = File(filesDir, "td/files").apply { mkdirs() }.absolutePath,
                                systemLanguageCode = "fa",
                            )
                            client?.send(parse(request))
                        }
                    }
                    AuthStep.READY -> {
                        log("logged in")
                        _busy.value = false
                    }
                    AuthStep.CLOSED -> log("TDLib closed the session")
                    else -> log("waiting for: ${_auth.value.prompt ?: _auth.value.step.name.lowercase()}")
                }
            }
            "updateConnectionState" -> {
                val state = update["state"]?.jsonObject?.get("@type")?.jsonPrimitive?.content
                log("connection: ${state?.removePrefix("connectionState")?.lowercase() ?: "?"}")
            }
            "error" -> {
                val code = update["code"]?.jsonPrimitive?.longOrNull ?: 0
                val text = update["message"]?.jsonPrimitive?.content ?: "unknown error"
                _auth.value = _auth.value.copy(error = "$code $text")
                _busy.value = false
            }
            "updateNewChat" -> Unit   // chat list is read on demand during sync
        }
    }

    suspend fun submitPhone(phone: String) {
        val client = client ?: return
        _busy.value = true
        client.send(parse(TdRequests.setPhoneNumber(phone)))
        _busy.value = false
    }

    suspend fun submitCode(code: String) {
        val client = client ?: return
        _busy.value = true
        client.send(parse(TdRequests.checkCode(code)))
        _busy.value = false
    }

    suspend fun submitPassword(password: String) {
        val client = client ?: return
        _busy.value = true
        client.send(parse(TdRequests.checkPassword(password)))
        _busy.value = false
    }

    /**
     * Fetches the newest slice of the top chats. This is the "useful in minutes" pass from the sync
     * planner: deep backfill is deliberately a separate, slower job.
     */
    suspend fun syncRecent(maxChats: Int = 20, perChat: Int = 100): Int {
        val client = client ?: return 0
        if (!_auth.value.isLoggedIn) {
            log("not logged in yet")
            return 0
        }
        _busy.value = true
        var added = 0
        try {
            val chatsResponse = client.send(parse(TdRequests.getChats(maxChats)))
            val chatIds = extractChatIds(chatsResponse)
            log("chat list: ${chatIds.size} chat(s)")
            for (chatId in chatIds.take(maxChats)) {
                val chatResponse = client.send(parse(TdRequests.getChat(chatId)))
                val chat: TelegramChat? = chatResponse?.let { TelegramMapping.chatFrom(it.toString()) }
                val history = client.send(parse(TdRequests.getChatHistory(chatId, limit = perChat)))
                if (history == null) {
                    log("chat $chatId: no answer")
                    continue
                }
                val messages = TelegramMapping.fromHistoryPage(history.toString())
                added += store.merge(messages, chat, nowMs = System.currentTimeMillis())
                _messageCount.value = store.messages().size
                log("chat ${chat?.title ?: chatId}: +${messages.size} message(s)")
            }
            log("sync done, +$added message(s)")
        } catch (t: Throwable) {
            log("sync failed: ${t.message ?: t::class.simpleName}")
        } finally {
            _busy.value = false
        }
        return added
    }

    private fun extractChatIds(response: JsonObject?): List<Long> {
        val array = response?.get("chat_ids") as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.longOrNull }
    }

    fun stop() {
        // post(), not send(): logging out must not wait for an answer that will never arrive.
        runCatching { client?.post(parse(TdRequests.logOut())) }
        authJob?.cancel()
        client?.close()
        client = null
        authJob = null
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        private fun parse(raw: String): JsonObject =
            json.parseToJsonElement(raw) as JsonObject
    }
}

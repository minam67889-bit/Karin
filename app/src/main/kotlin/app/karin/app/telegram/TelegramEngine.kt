package app.karin.app.telegram

import app.karin.telegram.AuthState
import app.karin.telegram.AuthStep
import app.karin.telegram.TdRequests
import app.karin.telegram.TelegramAuth
import app.karin.telegram.ChatKind
import app.karin.telegram.ChatSyncState
import app.karin.telegram.SyncAction
import app.karin.telegram.SyncPlanner
import app.karin.telegram.TelegramChat
import app.karin.telegram.TelegramMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    private val planner = SyncPlanner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var client: TdClient? = null
    private var authJob: Job? = null
    private var autoSynced = false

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
                        // First sync without being asked: a login that produces an empty screen looks
                        // broken even when it succeeded. Guarded so a re-emitted state cannot stack
                        // two syncs.
                        if (!autoSynced) {
                            autoSynced = true
                            scope.launch {
                                val added = sync()
                                log("initial sync: $added message(s)")
                            }
                        }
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
            "updateNewMessage" -> {
                // Live messages arrive while the app is open: store them immediately, so a chat is
                // searchable seconds after it happens, not after the next full sync.
                TelegramMapping.fromUpdate(update.toString())?.let { message ->
                    store.merge(listOf(message), chat = null, nowMs = System.currentTimeMillis())
                    _messageCount.value = store.messages().size
                }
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
     * Sync driven by [SyncPlanner] (docs/TELEGRAM_INTEGRATION.md §4): recent slice of every active
     * chat first, then older pages, with flood-waits respected instead of hammering Telegram.
     *
     * Each iteration is one server call; the loop stops when the planner says Idle or the budget is
     * spent. Progress is written to the store as it goes, so stopping halfway keeps what was fetched.
     */
    suspend fun sync(maxSteps: Int = 40, perChat: Int = 100): Int {
        val client = client ?: return 0
        if (!_auth.value.isLoggedIn) {
            log("not logged in yet")
            return 0
        }
        _busy.value = true
        var stored = 0
        try {
            val listResponse = client.send(parse(TdRequests.getChats(100)))
            val chatIds = extractChatIds(listResponse)
            log("chat list: ${chatIds.size}")

            // Known chats keep their cursors; new ones start empty and get the recent slice.
            val states = linkedMapOf<Long, ChatSyncState>()
            for (chatId in chatIds) {
                val known = store.chats().firstOrNull { it.id == chatId }
                states[chatId] = ChatSyncState(
                    chatId = chatId.toString(),
                    kind = ChatKind.PRIVATE,
                    lastMessageAtMs = known?.newestMessageMs ?: 0,
                    recentSliceDone = (known?.messageCount ?: 0) > 0,
                )
            }
            if (states.isEmpty()) {
                log("no chats to sync")
                return 0
            }

            var steps = 0
            while (steps < maxSteps) {
                val action = planner.next(states.values.toList(), System.currentTimeMillis())
                when (action) {
                    is SyncAction.Idle -> {
                        log("sync complete: +$stored message(s)")
                        break
                    }
                    is SyncAction.Wait -> {
                        val waitMs = (action.untilMs - System.currentTimeMillis()).coerceIn(0, 60_000)
                        log("server asked to wait: ${action.reason} (${waitMs / 1000}s)")
                        delay(waitMs)
                        break
                    }
                    is SyncAction.FetchRecent -> {
                        val chatId = action.chatId.toLongOrNull() ?: break
                        stored += fetch(client, chatId, fromMessageId = 0, limit = action.limit, states)
                    }
                    is SyncAction.FetchOlder -> {
                        val chatId = action.chatId.toLongOrNull() ?: break
                        stored += fetch(client, chatId, fromMessageId = action.fromMessageId, limit = action.limit, states)
                    }
                }
                steps++
            }
            _messageCount.value = store.messages().size
        } catch (t: Throwable) {
            log("sync failed: ${t.message ?: t::class.simpleName}")
        } finally {
            _busy.value = false
        }
        return stored
    }

    /** One page. Updates the chat's cursor so the planner makes progress instead of looping. */
    private suspend fun fetch(
        client: TdClient,
        chatId: Long,
        fromMessageId: Long,
        limit: Int,
        states: MutableMap<Long, ChatSyncState>,
    ): Int {
        val history = client.send(parse(TdRequests.getChatHistory(chatId, fromMessageId, limit)))
            ?: run {
                states[chatId] = states.getValue(chatId).copy(consecutiveErrors = states.getValue(chatId).consecutiveErrors + 1)
                log("chat $chatId: no answer")
                return 0
            }
        val error = history["@type"]?.jsonPrimitive?.content
        if (error == "error") {
            val code = history["code"]?.jsonPrimitive?.longOrNull ?: 0
            val message = history["message"]?.jsonPrimitive?.content ?: ""
            val floodSeconds = FLOOD_WAIT.find(message)?.groupValues?.get(1)?.toLongOrNull()
            val current = states.getValue(chatId)
            states[chatId] = if (floodSeconds != null) {
                log("flood wait ${floodSeconds}s on chat $chatId")
                current.copy(floodWaitUntilMs = System.currentTimeMillis() + floodSeconds * 1000)
            } else {
                log("chat $chatId error $code: $message")
                current.copy(consecutiveErrors = current.consecutiveErrors + 1)
            }
            return 0
        }

        val messages = TelegramMapping.fromHistoryPage(history.toString())
        val chat = store.chats().firstOrNull { it.id == chatId }?.let {
            TelegramChat(it.id, it.title, runCatching { ChatKind.valueOf(it.kind) }.getOrDefault(ChatKind.PRIVATE))
        }
        val added = store.merge(messages, chat, nowMs = System.currentTimeMillis())
        val current = states.getValue(chatId)
        states[chatId] = current.copy(
            recentSliceDone = current.recentSliceDone || fromMessageId == 0L,
            oldestLoadedMsgId = messages.minOfOrNull { it.id } ?: current.oldestLoadedMsgId,
            fullyBackfilled = messages.isEmpty(),
            consecutiveErrors = 0,
        )
        if (added > 0) log("chat $chatId: +$added")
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
        private val FLOOD_WAIT = Regex("""FLOOD_WAIT_(\d+)""")
        private val json = Json { ignoreUnknownKeys = true }

        private fun parse(raw: String): JsonObject =
            json.parseToJsonElement(raw) as JsonObject
    }
}

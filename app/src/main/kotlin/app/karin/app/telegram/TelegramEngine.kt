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

    private val _connection = MutableStateFlow("offline")
    val connection: StateFlow<String> = _connection.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messageCount = MutableStateFlow(store.messages().size)
    val messageCount: StateFlow<Int> = _messageCount.asStateFlow()

    val available: Boolean get() = TdJson.available

    private fun log(line: String) {
        _log.update { (it + line).takeLast(60) }
        // The same sentence goes to the file, so a failure survives the process (D-088).
        app.karin.app.diagnostic.DiagnosticLog.event("TELEGRAM", line)
    }

    /**
     * Stops the client and starts it again.
     *
     * `libtdjson` holds a lock on the message database; a process that was killed while it was open can
     * leave the next start confused, and there was no way out of that state except reinstalling. This
     * closes (which releases the lock) and reconnects with the stored credentials.
     */
    suspend fun restart(apiId: Int, apiHash: String) {
        // Graceful first: TDLib is told to close its database and we wait for its own confirmation,
        // because a session killed mid-write is a session that asks for the phone number again (D-086).
        runCatching { client?.shutdown() }
        client = null
        authJob?.cancel()
        authJob = null
        _auth.value = AuthState(step = AuthStep.NEED_PARAMETERS)
        autoSynced = false
        connect(apiId, apiHash)
    }

    /** Starts TDLib and walks the authorization handshake as far as it can without the user. */
    fun connect(apiId: Int, apiHash: String) {
        if (!available) {
            log("TDLib is not part of this build (stub). Nothing can be synced.")
            return
        }
        if (client != null) return
        store.saveCredentials(TelegramCredentials(apiId, apiHash))
        val dbDir = File(filesDir, "td/db").apply { mkdirs() }
        log("starting TDLib (session in " + dbDir.name + "), this reuses the existing login")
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
                    ?.removePrefix("connectionState")?.lowercase() ?: "?"
                _connection.value = state
                log("connection: $state")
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
            "updateMessageContent" -> {
                TelegramMapping.editFromUpdate(update.toString())?.let { (chatId, msgId, text) ->
                    store.applyEdit(chatId, msgId, text, System.currentTimeMillis())
                }
            }
            "updateDeleteMessages" -> {
                val permanent = update["is_permanent"]?.jsonPrimitive?.content == "true"
                val chatId = update["chat_id"]?.jsonPrimitive?.longOrNull
                val ids = (update["message_ids"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.longOrNull }?.toSet().orEmpty()
                if (permanent && chatId != null && ids.isNotEmpty()) {
                    store.deleteMessages(chatId, ids)
                    _messageCount.value = store.messages().size
                }
            }
            "updateChatTitle" -> {
                val chatId = update["chat_id"]?.jsonPrimitive?.longOrNull
                val title = update["title"]?.jsonPrimitive?.content
                if (chatId != null && !title.isNullOrBlank()) {
                    store.chat(chatId)?.let { store.saveChats(listOf(it.copy(title = title))) }
                }
            }
            "updateNewChat" -> {
                val chatObj = update["chat"]?.jsonObject?.toString()
                if (chatObj != null) {
                    TelegramMapping.chatFrom(chatObj)?.let { mapped ->
                        store.saveChats(listOf(StoredChat(mapped.id, mapped.title, mapped.kind.name)))
                    }
                }
            }
        }
    }

    private fun surfaceIfError(reply: JsonObject?, action: String) {
        if (reply == null) {
            _auth.value = _auth.value.copy(error = "Telegram did not answer ($action) — check your connection and try again.")
            return
        }
        if (reply["@type"]?.jsonPrimitive?.content == "error") {
            val code = reply["code"]?.jsonPrimitive?.longOrNull ?: 0
            val raw = reply["message"]?.jsonPrimitive?.content ?: "unknown error"
            val friendly = when {
                raw.contains("PHONE_NUMBER_INVALID", true) -> "Phone number format is invalid. Use international format, e.g. +98912…"
                raw.contains("PHONE_CODE_INVALID", true) -> "That login code was incorrect. Please check and enter it again."
                raw.contains("PHONE_CODE_EXPIRED", true) -> "That login code expired. Request a new one."
                raw.contains("PASSWORD_HASH_INVALID", true) -> "Incorrect two-step verification password."
                raw.contains("FLOOD_WAIT", true) || code == 429L -> "Too many attempts. Please wait a moment before retrying ($raw)."
                else -> "$raw (code $code)"
            }
            _auth.value = _auth.value.copy(error = friendly)
            log("$action rejected: $code $raw")
        }
    }

    suspend fun submitPhone(phone: String) {
        val client = client ?: return
        val normalized = phone.trim().replace(" ", "")
        if (normalized.isBlank()) {
            _auth.value = _auth.value.copy(error = "Enter your phone number in international format (+98912…).")
            return
        }
        _busy.value = true
        _auth.value = _auth.value.copy(error = null)
        try {
            surfaceIfError(client.send(parse(TdRequests.setPhoneNumber(normalized))), "phone")
        } finally {
            _busy.value = false
        }
    }

    suspend fun submitCode(code: String) {
        val client = client ?: return
        _busy.value = true
        _auth.value = _auth.value.copy(error = null)
        try {
            surfaceIfError(client.send(parse(TdRequests.checkCode(code.trim()))), "code")
        } finally {
            _busy.value = false
        }
    }

    suspend fun submitPassword(password: String) {
        val client = client ?: return
        _busy.value = true
        _auth.value = _auth.value.copy(error = null)
        try {
            surfaceIfError(client.send(parse(TdRequests.checkPassword(password))), "password")
        } finally {
            _busy.value = false
        }
    }

    /**
     * Discovers the account's chats and stores their titles, without downloading a single message.
     *
     * Browsing has to come before syncing: the owner must be able to see «this is my family group,
     * this is a channel of noise» and choose. Titles come from `getChat`; known chats are not asked
     * for again, so a second refresh is cheap.
     */
    suspend fun refreshChatList(limit: Int = 100): List<StoredChat> {
        val client = client ?: return store.chats()
        if (!_auth.value.isLoggedIn) {
            log("not logged in yet")
            return store.chats()
        }
        _busy.value = true
        try {
            // Ask TDLib to fetch the server-side chat list into its cache first (404 = already complete).
            client.send(parse(TdRequests.loadChats(limit)), timeoutMs = 15_000)
            val listResponse = client.send(parse(TdRequests.getChats(limit))) ?: run {
                log("chat list: no answer")
                return store.chats()
            }
            val ids = extractChatIds(listResponse)
            log("chat list: ${ids.size} chat(s)")
            val known = store.chats().associateBy { it.id }
            val discovered = mutableListOf<StoredChat>()
            for (id in ids) {
                val cached = known[id]
                if (cached != null && cached.title.isNotBlank()) {
                    discovered += cached
                    continue
                }
                val chatResponse = client.send(parse(TdRequests.getChat(id)), timeoutMs = 15_000)
                val parsed = chatResponse?.toString()?.let { TelegramMapping.chatFrom(it) }
                discovered += StoredChat(
                    id = id,
                    title = parsed?.title?.takeIf { it.isNotBlank() } ?: "chat $id",
                    kind = (parsed?.kind ?: ChatKind.PRIVATE).name,
                    newestMessageMs = cached?.newestMessageMs ?: 0,
                    messageCount = cached?.messageCount ?: 0,
                )
            }
            store.saveChats(discovered)
            log("chats stored: ${discovered.size}")
        } catch (t: Throwable) {
            log("chat list failed: ${t.message ?: t::class.simpleName}")
        } finally {
            _busy.value = false
        }
        return store.chats()
    }

    /**
     * Sync driven by [SyncPlanner] (docs/TELEGRAM_INTEGRATION.md §4): recent slice of every active
     * chat first, then older pages, with flood-waits respected instead of hammering Telegram.
     *
     * Each iteration is one server call; the loop stops when the planner says Idle or the budget is
     * spent. Progress is written to the store as it goes, so stopping halfway keeps what was fetched.
     */
    suspend fun sync(chats: Set<Long>? = null, maxSteps: Int = 40, perChat: Int = 100): Int {
        val client = client ?: return 0
        if (!_auth.value.isLoggedIn) {
            log("not logged in yet")
            return 0
        }
        _busy.value = true
        var stored = 0
        try {
            // Only the chats the owner picked reach the planner. `null` means "whatever is in memory", capped at
            // twelve: the login sync used to request all 100 known chats at once, which is 100 chats × 3
            // attempts of refusals and a phone that looked broken (D-098).
            val chatIds = chats?.toList()
                ?: store.selectedChats().takeIf { it.isNotEmpty() }
                ?: store.chats().take(12).map { it.id }
            if (chatIds.isEmpty()) {
                log("no chat selected — refresh the chat list first")
                return 0
            }
            log("syncing ${chatIds.size} chat(s)")

            // Restore persisted cursors so incremental sync fetches new messages and backfill resumes cleanly.
            val states = linkedMapOf<Long, ChatSyncState>()
            for (chatId in chatIds) {
                val known = store.chat(chatId)
                val kind = known?.kind?.let { runCatching { ChatKind.valueOf(it) }.getOrNull() } ?: ChatKind.PRIVATE
                states[chatId] = ChatSyncState(
                    chatId = chatId.toString(),
                    kind = kind,
                    lastMessageAtMs = known?.newestMessageMs ?: 0,
                    newestLoadedMsgId = known?.newestLoadedMsgId,
                    oldestLoadedMsgId = known?.oldestLoadedMsgId,
                    // Always check the head once per sync so messages missed while offline are picked up.
                    recentSliceDone = false,
                    fullyBackfilled = known?.fullyBackfilled ?: false,
                    floodWaitUntilMs = known?.floodWaitUntilMs,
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
                        val remaining = action.untilMs - System.currentTimeMillis()
                        if (remaining > 60_000L) {
                            log("rate-limited for ${remaining / 1000}s — pausing sync for later")
                            break
                        }
                        val waitMs = remaining.coerceAtLeast(500L)
                        log("server asked to wait: ${action.reason} (${waitMs / 1000}s)")
                        delay(waitMs)
                        continue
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
        // Load the chat first (D-098). Without this the first sync of a resumed session asks for history of
        // chats TDLib has not loaded yet and gets 400 CHAT_NOT_FOUND for every one of them.
        client.send(parse(TdRequests.getChat(chatId)))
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
            } else if (message.contains("CHAT_NOT_FOUND", ignoreCase = true) ||
                message.contains("Chat not found", ignoreCase = true)
            ) {
                // Not "retry": this chat is not reachable from this client (left, banned, or a stale id in our
                // own file). Retrying it three times per sync is how a startup produced 300 errors and no text.
                log("chat $chatId is not available to this account — skipped")
                current.copy(
                    recentSliceDone = true,
                    fullyBackfilled = true,
                    consecutiveErrors = 99,   // the planner gives up at 3; 99 keeps it out of every future sync
                )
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
        // TDLib often returns a single cached message on the first getChatHistory(0) call;
        // pull one follow-up page immediately so the recent slice is genuinely populated.
        var collected = messages
        if (fromMessageId == 0L && collected.size in 1..2 && limit > 2) {
            val pivot = collected.minOf { it.id }
            val follow = client.send(parse(TdRequests.getChatHistory(chatId, pivot, limit)))
            if (follow != null && follow["@type"]?.jsonPrimitive?.content != "error") {
                collected = (collected + TelegramMapping.fromHistoryPage(follow.toString()))
                    .distinctBy { it.chatId to it.id }
            }
        }
        val reachedEnd = collected.isEmpty() || (fromMessageId != 0L && collected.size == 1 && collected.first().id == fromMessageId)
        val added = store.merge(collected, chat, nowMs = System.currentTimeMillis(), fullyBackfilled = if (reachedEnd) true else null)
        val current = states.getValue(chatId)
        val newOldest = listOfNotNull(current.oldestLoadedMsgId, collected.minOfOrNull { it.id }).minOrNull()
        val newNewest = listOfNotNull(current.newestLoadedMsgId, collected.maxOfOrNull { it.id }).maxOrNull()
        states[chatId] = current.copy(
            recentSliceDone = current.recentSliceDone || fromMessageId == 0L,
            newestLoadedMsgId = newNewest,
            oldestLoadedMsgId = newOldest,
            fullyBackfilled = current.fullyBackfilled || reachedEnd,
            consecutiveErrors = 0,
        )
        if (added > 0) log("chat $chatId: +$added")
        return added
    }

    /** Newest page of one chat, for the "fetch now" button in the chat view. */
    suspend fun fetchNewest(chatId: Long, limit: Int = 50): Int {
        val client = client ?: return 0
        _busy.value = true
        return try {
            val states = linkedMapOf(
                chatId to ChatSyncState(
                    chatId = chatId.toString(),
                    kind = ChatKind.PRIVATE,
                    lastMessageAtMs = store.chat(chatId)?.newestMessageMs ?: 0,
                ),
            )
            fetch(client, chatId, fromMessageId = 0, limit = limit, states = states)
        } catch (t: Throwable) {
            log("fetch failed: ${t.message ?: t::class.simpleName}")
            0
        } finally {
            _busy.value = false
            _messageCount.value = store.messages().size
        }
    }

    /** Older page of one chat, continuing before [fromMessageId] (0 means "the beginning"). */
    suspend fun fetchOlder(chatId: Long, fromMessageId: Long, limit: Int = 100): Int {
        val client = client ?: return 0
        _busy.value = true
        return try {
            val states = linkedMapOf(
                chatId to ChatSyncState(
                    chatId = chatId.toString(),
                    kind = ChatKind.PRIVATE,
                    lastMessageAtMs = store.chat(chatId)?.newestMessageMs ?: 0,
                ),
            )
            fetch(client, chatId, fromMessageId = fromMessageId, limit = limit, states = states)
        } catch (t: Throwable) {
            log("older page failed: ${t.message ?: t::class.simpleName}")
            0
        } finally {
            _busy.value = false
            _messageCount.value = store.messages().size
        }
    }

    private fun extractChatIds(response: JsonObject?): List<Long> {
        val array = response?.get("chat_ids") as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.longOrNull }
    }

    /** Closes the client but keeps the login (D-084): stopping the app must not log the owner out. */
    /**
     * Leaves the client running.
     *
     * The activity used to call a hard `close()` on disposal, which destroyed the TDLib handle while it
     * was still writing — the next launch then looked logged out (D-086). TDLib is process-scoped now:
     * it lives as long as the app does, and only an explicit restart or log-out shuts it down.
     */
    fun keepAlive() {
        log("client kept alive across screen changes")
    }

    /** Size of TDLib's own database directory — the evidence that a session exists on disk. */
    fun databaseBytes(): Long = runCatching {
        File(filesDir, "td/db").walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)

    suspend fun stop() {
        // Log out first (fire and forget — the answer is a state update, not a reply), then close the
        // database properly so the next launch starts from a clean, logged-out state.
        runCatching { client?.post(parse(TdRequests.logOut())) }
        runCatching { client?.shutdown(3_000) }
        authJob?.cancel()
        authJob = null
        client = null
        _auth.value = AuthState(step = AuthStep.NEED_PARAMETERS)
        _connection.value = "closed"
    }

    companion object {
        // Matches both MTProto FLOOD_WAIT_42 and TDLib HTTP 429 "Too Many Requests: retry after 42".
        private val FLOOD_WAIT = Regex("""(?:FLOOD_WAIT_|retry after\s+)(\d+)""", RegexOption.IGNORE_CASE)
        private val json = Json { ignoreUnknownKeys = true }

        private fun parse(raw: String): JsonObject =
            json.parseToJsonElement(raw) as JsonObject
    }
}

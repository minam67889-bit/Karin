package app.karin.app.telegram

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
import app.karin.app.chat.ContextHit
import app.karin.telegram.AuthStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Screen state for Telegram. The API credentials are typed by the owner and stored encrypted —
 * the app never ships a shared api_id/api_hash, because that would make every install share one
 * identity with Telegram's servers and with whoever reads the repository.
 */
class TelegramController(
    session: AppSession,
    filesDir: File,
    private val scope: CoroutineScope,
    /** Hands a question plus its pinned context to the chat tab (D-095). Nothing else reaches across tabs. */
    private val onAsk: (String, List<ContextHit>) -> Unit = { _, _ -> },
) {

    companion object {
        /**
         * How many conversations may be part of the assistant's memory. Not a technical limit — a
         * psychological one: a list where everything is selected is the same as no selection at all, and the
         * model then answers from whatever happens to rank. Five is enough for family, work and one group.
         */
        const val MAX_MEMORY_CHATS = 5
    }
    private val store = session.telegram
    // Process-scoped, so a recreated activity does not open a second client on the same database.
    val engine: TelegramEngine = TelegramHost.engine(store, filesDir)

    var apiId by mutableStateOf(store.credentials()?.apiId?.toString() ?: "")
        private set
    var apiHash by mutableStateOf(store.credentials()?.apiHash ?: "")
        private set
    var phone by mutableStateOf("")
        private set
    var code by mutableStateOf("")
        private set
    var password by mutableStateOf("")
        private set

    var chats by mutableStateOf(store.chats())
        private set
    var messages by mutableStateOf(store.messages().size)
        private set

    /** The newest line of each chat, for the list. A chat list without a preview is a list of names. */
    var previews by mutableStateOf<Map<Long, String>>(emptyMap())
        private set

    /** Chats the owner has chosen to keep in memory and let the model see (D-080). */
    var selected by mutableStateOf(store.selectedChats())
        private set

    /**
     * Chats kept warm: always in the assistant's context, a few lines each (D-094).
     *
     * Declared here rather than next to its toggle because [refresh] runs in `init` and reads it; a state
     * property touched before its own initialiser runs is a null delegate, not a default value.
     */
    var warm by mutableStateOf(store.warmChats())
        private set

    /** The chat being read, or null for the list. */
    var openChat by mutableStateOf<StoredChat?>(null)
        private set
    var openMessages by mutableStateOf<List<StoredTelegramMessage>>(emptyList())
        private set
    var chatQuery by mutableStateOf("")
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set

    /** Filter over the chat list, Telegram-style: typing hides rows instead of running a query. */
    var listQuery by mutableStateOf("")
        private set

    /** Multi-select mode: picking several chats at once, with a count, instead of a wall of checkboxes. */
    var selectMode by mutableStateOf(false)
        private set

    /** The message whose action sheet is open, if any. */
    var actionMessage by mutableStateOf<StoredTelegramMessage?>(null)
        private set

    val visibleChats: List<StoredChat>
        get() = if (listQuery.isBlank()) chats
        else chats.filter { it.title.contains(listQuery.trim(), ignoreCase = true) }

    fun onListQuery(value: String) { listQuery = value }

    fun toggleSelectMode() {
        selectMode = !selectMode
        if (!selectMode) notice = null
    }

    fun openActions(message: StoredTelegramMessage) { actionMessage = message }

    fun closeActions() { actionMessage = null }

    /** "Ask the assistant about this message" — the owner's finger as the retrieval query. */
    fun askAbout(message: StoredTelegramMessage) {
        val chat = openChat ?: return
        val hits = TelegramContext.around(chat.title, store.messages(chat.id), message.id)
        actionMessage = null
        if (hits.isEmpty()) {
            notice = "that message is no longer stored"
            return
        }
        app.karin.app.diagnostic.DiagnosticLog.event(
            "TELEGRAM", "owner asked about a message", "chat" to chat.title, "message" to message.id,
        )
        onAsk(TelegramContext.questionAbout(chat.title), hits)
    }

    /** Summarise the conversation that is open, newest 40 lines, from the assistant. */
    fun summarise() {
        val chat = openChat ?: return
        val hits = TelegramContext.recent(chat.title, store.messages(chat.id))
        if (hits.isEmpty()) {
            notice = "nothing stored in this chat yet — fetch it first"
            return
        }
        app.karin.app.diagnostic.DiagnosticLog.event(
            "TELEGRAM", "owner asked for a chat summary", "chat" to chat.title,
        )
        onAsk(TelegramContext.questionSummarise(chat.title), hits)
    }

    /** A reply in the owner's voice — written in the chat tab, never sent from here. */
    fun draftReply() {
        val chat = openChat ?: return
        val hits = TelegramContext.recent(chat.title, store.messages(chat.id), count = 12)
        if (hits.isEmpty()) {
            notice = "nothing stored in this chat yet — fetch it first"
            return
        }
        onAsk(TelegramContext.questionDraftReply(chat.title), hits)
    }

    fun onApiId(value: String) { apiId = value.filter { it.isDigit() }.take(10) }
    fun onApiHash(value: String) { apiHash = value.trim() }
    fun onPhone(value: String) { phone = value.trim() }
    fun onCode(value: String) { code = value.trim() }
    fun onPassword(value: String) { password = value }

    val supported: Boolean get() = engine.available
    val step: AuthStep get() = engine.auth.value.step

    init {
        // Read what is already on disk before anything touches the network: the chat list and the
        // selection must be visible even while TDLib is still connecting (D-086).
        refresh()
        // Resume by itself. TDLib keeps its session in filesDir/td/db, so a restart does not need a
        // phone number again — it needs the client to be started with the same parameters (D-084).
        if (supported) {
            val saved = store.credentials()
            if (saved != null) {
                apiId = saved.apiId.toString()
                apiHash = saved.apiHash
                engine.connect(saved.apiId, saved.apiHash)
            }
        }
    }

    /** How much of the app's storage the Telegram session occupies, in MB. */
    val databaseMb: Long get() = engine.databaseBytes() / (1024 * 1024)

    /** Encrypted documents that failed to open, with the reason — an empty list is not "you have nothing". */
    val storeProblems: List<Pair<String, String>>
        get() = app.karin.app.store.StoreHealth.all().filter { it.first.startsWith("telegram") || it.first.startsWith("write:telegram") }

    /** Writes the visible state of the Telegram tab into the diagnostic file (D-088). */
    fun logSnapshot() {
        app.karin.app.diagnostic.DiagnosticLog.event(
            "SNAPSHOT", "telegram tab",
            "supported" to supported,
            "step" to step.name,
            "connection" to engine.connection.value,
            "chats" to chats.size,
            "selected" to selected.size,
            "messages" to messages,
            "dbMb" to databaseMb,
            "authError" to engine.auth.value.error,
            "storeProblems" to storeProblems.size,
            "notice" to notice,
        )
        notice = "state written to the log"
    }

    /** Re-reads everything from disk; the button that answers "did it really save my chats?". */
    fun reloadStored() {
        refresh()
        notice = "re-read from disk: ${chats.size} chat(s), ${selected.size} selected, $messages message(s)"
    }

    /** Closes the client and starts it again — the escape hatch for a stuck or locked session. */
    fun reconnect() {
        val id = apiId.toIntOrNull()
        val hash = apiHash
        if (id == null || hash.length < 16) {
            notice = "api_id/api_hash are missing; they cannot be recovered from the session"
            return
        }
        scope.launch {
            notice = "closing TDLib properly, then starting it again…"
            engine.restart(id, hash)
            refresh()
            notice = "TDLib restarted — the login is reused from disk"
        }
    }

    fun connect() {
        val id = apiId.toIntOrNull() ?: return
        if (apiHash.length < 16) return
        engine.connect(id, apiHash)
    }

    fun submitPhone() { scope.launch { engine.submitPhone(phone) } }

    fun submitCode() { scope.launch { engine.submitCode(code) } }

    fun submitPassword() { scope.launch { engine.submitPassword(password) } }

    /** Chat list from TDLib — titles only, not a single message. */
    fun loadChatList() {
        notice = null
        scope.launch {
            engine.refreshChatList()
            refresh()
            if (chats.isEmpty()) notice = "no chats came back; is the session logged in?"
        }
    }

    fun toggleWarm(chatId: Long) {
        val nowWarm = chatId !in warm
        store.setWarm(chatId, nowWarm)
        warm = store.warmChats()
        // Warming selects the chat, so the two switches can never contradict each other.
        selected = store.selectedChats()
        notice = if (nowWarm) {
            "kept warm: its newest messages are always in the assistant's context"
        } else {
            "no longer warm"
        }
    }

    fun toggleSelected(chatId: Long) {
        val nowSelected = chatId !in selected
        if (nowSelected && selected.size >= MAX_MEMORY_CHATS) {
            notice = "memory holds $MAX_MEMORY_CHATS chats — remove one before adding another"
            return
        }
        store.setSelected(chatId, nowSelected)
        selected = store.selectedChats()
        notice = if (nowSelected) {
            "${selected.size} of $MAX_MEMORY_CHATS chats in memory"
        } else {
            "${selected.size} of $MAX_MEMORY_CHATS chats in memory"
        }
    }

    fun selectAll(ids: Collection<Long>) {
        val room = (MAX_MEMORY_CHATS - selected.size).coerceAtLeast(0)
        ids.take(room).forEach { store.setSelected(it, true) }
        selected = store.selectedChats()
        if (ids.size > room) notice = "kept the first $room — memory holds $MAX_MEMORY_CHATS chats"
    }

    fun clearSelection() {
        selected.forEach { store.setSelected(it, false) }
        selected = emptySet()
    }

    /** Opens a chat and shows what is already stored — no network call just to read history. */
    fun open(chat: StoredChat) {
        openChat = chat
        chatQuery = ""
        actionMessage = null
        openMessages = store.messages(chat.id).sortedBy { it.dateMs }
    }

    fun closeChat() {
        openChat = null
        openMessages = emptyList()
        actionMessage = null
    }

    fun onChatQuery(value: String) {
        chatQuery = value
        val chat = openChat ?: return
        val all = store.messages(chat.id).sortedBy { it.dateMs }
        openMessages = if (value.isBlank()) all
        else all.filter { it.text.contains(value, ignoreCase = true) }
    }

    /** Fetch the newest slice of the open chat (the button that makes an empty chat fill). */
    fun fetchNewest() {
        val chat = openChat ?: return
        notice = null
        scope.launch {
            val added = engine.fetchNewest(chat.id, limit = 50)
            reloadOpen()
            notice = if (added > 0) "fetched $added message(s)" else "nothing new (or flood-wait, see log)"
        }
    }

    /** Older page of the open chat, for reading history backwards. */
    fun fetchOlder() {
        val chat = openChat ?: return
        notice = null
        scope.launch {
            loadingMore = true
            try {
                val oldest = store.messages(chat.id).minOfOrNull { it.id } ?: 0
                val added = engine.fetchOlder(chat.id, fromMessageId = if (oldest == 0L) 0 else oldest, limit = 100)
                reloadOpen()
                notice = when {
                    added > 0 -> "loaded $added older message(s)"
                    oldest == 0L -> "this chat has nothing to load yet"
                    else -> "no older messages (or flood-wait, see log)"
                }
            } finally {
                loadingMore = false
            }
        }
    }

    /** Sync only what the owner selected. With nothing selected it says so instead of guessing. */
    fun syncSelected() {
        if (selected.isEmpty()) {
            notice = "select at least one chat first — everything else would flood the model with noise"
            return
        }
        notice = null
        scope.launch {
            val added = engine.sync(chats = selected)
            refresh()
            openChat?.let { reloadOpen() }
            notice = "synced ${selected.size} chat(s): +$added message(s)"
        }
    }

    fun sync() = syncSelected()

    private fun reloadOpen() {
        val chat = openChat ?: return
        val all = store.messages(chat.id).sortedBy { it.dateMs }
        openMessages = if (chatQuery.isBlank()) all
        else all.filter { it.text.contains(chatQuery, ignoreCase = true) }
    }

    fun refresh() {
        chats = store.chats()
        val all = store.messages()
        messages = all.size
        previews = all.groupBy { it.chatId }.mapValues { (_, list) ->
            list.maxByOrNull { it.dateMs }?.text?.replace('\n', ' ')?.trim()?.take(90).orEmpty()
        }
        selected = store.selectedChats()
        warm = store.warmChats()
    }

    /**
     * Nothing to do on the way out (D-086).
     *
     * The engine is process-scoped and TDLib is *not* shut down when the screen goes away: a database
     * destroyed mid-write is exactly the "I have to log in again" the owner kept hitting.
     */
    fun dispose() = engine.keepAlive()

    fun forgetEverything() {
        scope.launch {
            notice = "logging out and wiping the local copy…"
            runCatching { engine.stop() }
            store.clear()
            refresh()
            notice = "logged out; the local account data is gone"
        }
    }
}

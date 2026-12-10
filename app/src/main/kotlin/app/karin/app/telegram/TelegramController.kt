package app.karin.app.telegram

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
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
) {
    private val store = session.telegram
    val engine = TelegramEngine(store, filesDir)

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

    /** Chats the owner has chosen to keep in memory and let the model see (D-080). */
    var selected by mutableStateOf(store.selectedChats())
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

    fun onApiId(value: String) { apiId = value.filter { it.isDigit() }.take(10) }
    fun onApiHash(value: String) { apiHash = value.trim() }
    fun onPhone(value: String) { phone = value.trim() }
    fun onCode(value: String) { code = value.trim() }
    fun onPassword(value: String) { password = value }

    val supported: Boolean get() = engine.available
    val step: AuthStep get() = engine.auth.value.step

    init {
        // Resume by itself. TDLib keeps its session in filesDir/td/db, so a restart does not need a
        // phone number again — it needs the client to be started with the same parameters (D-084).
        // Without this, closing the app looked exactly like being logged out.
        if (supported) {
            val saved = store.credentials()
            if (saved != null) {
                apiId = saved.apiId.toString()
                apiHash = saved.apiHash
                engine.connect(saved.apiId, saved.apiHash)
            }
        }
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
            notice = "restarting TDLib…"
            engine.restart(id, hash)
            refresh()
            notice = "TDLib restarted"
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

    fun toggleSelected(chatId: Long) {
        val nowSelected = chatId !in selected
        store.setSelected(chatId, nowSelected)
        selected = store.selectedChats()
    }

    fun selectAll(ids: Collection<Long>) {
        ids.forEach { store.setSelected(it, true) }
        selected = store.selectedChats()
    }

    fun clearSelection() {
        selected.forEach { store.setSelected(it, false) }
        selected = emptySet()
    }

    /** Opens a chat and shows what is already stored — no network call just to read history. */
    fun open(chat: StoredChat) {
        openChat = chat
        chatQuery = ""
        openMessages = store.messages(chat.id).sortedBy { it.dateMs }
    }

    fun closeChat() {
        openChat = null
        openMessages = emptyList()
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
        messages = store.messages().size
        selected = store.selectedChats()
    }

    /** Called when the session goes away: releases the database lock, keeps the login. */
    fun dispose() = engine.close()

    fun forgetEverything() {
        engine.stop()
        store.clear()
        refresh()
    }
}

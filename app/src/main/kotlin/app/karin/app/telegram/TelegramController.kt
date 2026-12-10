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

    fun setApiId(value: String) { apiId = value.filter { it.isDigit() }.take(10) }
    fun setApiHash(value: String) { apiHash = value.trim() }
    fun setPhone(value: String) { phone = value.trim() }
    fun setCode(value: String) { code = value.trim() }
    fun setPassword(value: String) { password = value }

    val supported: Boolean get() = engine.available
    val step: AuthStep get() = engine.auth.value.step

    fun connect() {
        val id = apiId.toIntOrNull() ?: return
        if (apiHash.length < 16) return
        engine.connect(id, apiHash)
    }

    fun submitPhone() { scope.launch { engine.submitPhone(phone) } }

    fun submitCode() { scope.launch { engine.submitCode(code) } }

    fun submitPassword() { scope.launch { engine.submitPassword(password) } }

    fun sync() {
        scope.launch {
            engine.syncRecent()
            refresh()
        }
    }

    fun refresh() {
        chats = store.chats()
        messages = store.messages().size
    }

    fun forgetEverything() {
        engine.stop()
        store.clear()
        refresh()
    }
}

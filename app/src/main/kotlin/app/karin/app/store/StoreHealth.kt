package app.karin.app.store

import java.util.concurrent.ConcurrentHashMap

/**
 * Which encrypted documents failed to open, and why (D-086).
 *
 * [EncryptedJson] has always swallowed a decryption error and returned the empty state — the right
 * behaviour for the tab that reads it, and the wrong one for the person looking at an empty Telegram
 * list wondering whether the app forgot everything. A silent `catch` turned a real failure (a rotated
 * Keystore key, a truncated file, a changed AAD) into "you have no chats".
 *
 * This registry keeps the file name and the exception for as long as the process lives; the Status and
 * Telegram screens print it. Nothing here is a claim that data was lost — it is the sentence "this file
 * could not be read", which is what was missing.
 */
object StoreHealth {

    private val problems = ConcurrentHashMap<String, String>()

    fun readFailed(name: String, error: Throwable) {
        problems[name] = (error::class.simpleName ?: "error") + ": " + (error.message ?: "no message")
    }

    fun readOk(name: String) {
        problems.remove(name)
    }

    fun writeFailed(name: String, error: Throwable) {
        problems["write:$name"] = (error::class.simpleName ?: "error") + ": " + (error.message ?: "no message")
    }

    fun of(name: String): String? = problems[name]

    fun all(): List<Pair<String, String>> = problems.entries.sortedBy { it.key }.map { it.key to it.value }

    fun clear() = problems.clear()
}

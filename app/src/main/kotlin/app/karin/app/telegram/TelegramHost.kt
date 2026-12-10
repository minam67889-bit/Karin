package app.karin.app.telegram

import java.io.File

/**
 * One TDLib client per process, not one per screen (D-086).
 *
 * TDLib keeps a lock on its database directory. Building the engine inside the Compose tree meant every
 * activity recreation (rotation, returning from the background, a theme change) opened a *second* client
 * on the same directory, and the second one is the one that fails: the chat list is empty, the session
 * looks broken, and the previous login appears to have been forgotten. The engine now outlives the
 * screen, and `connect` is idempotent, so re-entering the tab costs nothing.
 */
object TelegramHost {

    @Volatile
    private var engine: TelegramEngine? = null

    fun engine(store: TelegramStore, filesDir: File): TelegramEngine =
        engine ?: synchronized(this) {
            engine ?: TelegramEngine(store, filesDir).also { engine = it }
        }

    /** Only for tests and for a clean logout; normal screens never call this. */
    fun reset() {
        engine = null
    }
}

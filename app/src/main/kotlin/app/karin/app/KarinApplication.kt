package app.karin.app

import android.app.Application

/**
 * Deliberately boring. `SYSTEM_ARCHITECTURE.md` §6: no I/O, no engine warm-up and no database open
 * in `onCreate` — a 2.4 GB model load at launch would make the app feel broken and burn battery.
 */
class KarinApplication : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything else: a file that records what happens, so a failure on the phone can be read
        // later instead of guessed at (D-088).
        app.karin.app.diagnostic.DiagnosticLog.init(this)
        app.karin.app.diagnostic.DiagnosticLog.event("APP", "application created", "version" to "0.1.0-m1")
        graph = AppGraph(this)
        // A schedule survives reboots and app kills; enqueueing it again is a no-op (KEEP).
        runCatching { app.karin.app.capture.TranscriptionWorker.schedule(this) }
    }
}

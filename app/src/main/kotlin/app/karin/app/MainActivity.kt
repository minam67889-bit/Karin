package app.karin.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.karin.app.capture.CaptureController
import app.karin.app.chat.ChatController
import app.karin.app.memory.CardsController
import app.karin.app.model.ModelsController
import app.karin.app.ui.KarinTheme
import app.karin.app.telegram.TelegramController
import app.karin.app.ui.CaptureScreen
import app.karin.app.ui.ChatScreen
import app.karin.app.ui.HomeScreen
import app.karin.app.ui.LockScreen
import app.karin.app.ui.MemoryScreen
import app.karin.app.ui.SettingsScreen
import app.karin.app.ui.TelegramScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as KarinApplication).graph
        setContent {
            KarinTheme { KarinRoot(graph) }
        }
    }
}

@Composable
fun KarinRoot(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<AppSession?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var unlocking by remember { mutableStateOf(false) }

    val current = session
    if (current == null) {
        LockScreen(
            errorMessage = if (unlocking) null else error,
            onUnlock = {
                if (unlocking) return@LockScreen
                unlocking = true
                error = null
                scope.launch {
                    graph.unlock().fold(
                        onSuccess = {
                            session = it
                            app.karin.app.diagnostic.DiagnosticLog.event("SESSION", "unlocked")
                        },
                        onFailure = {
                            app.karin.app.diagnostic.DiagnosticLog.error("SESSION", "unlock failed", it)
                            error = it.message ?: "unlock failed"
                        },
                    )
                    unlocking = false
                }
            },
        )
    } else {
        AppShell(graph, current)
    }
}

// One glyph per tab, and never a first letter: "Memory" and "Models" both start with M and the bar showed
// two identical "M"s, which is how a navigation bar stops being read (D-097).
private enum class Tab(val label: String, val glyph: String) {
    HOME("Home", "⌂"),
    MEMORY("Memory", "◈"),
    RECORD("Record", "●"),
    CONVERSATIONS("Chats", "◎"),
    SETTINGS("Settings", "⚙"),
}

@Composable
private fun AppShell(graph: AppGraph, session: AppSession) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(Tab.HOME) }
    var showTelegram by remember { mutableStateOf(false) }
    val appContext = LocalContext.current.applicationContext
    // One TDLib client for the whole process: the assistant's read-only tool and the Telegram tab must never
    // open two clients on the same database (D-086, D-100).
    val telegramEngine = remember(session) {
        app.karin.app.telegram.TelegramHost.engine(session.telegram, appContext.filesDir)
    }
    val toolRunner = remember(session) {
        app.karin.app.chat.CloudToolRunner(
            telegram = app.karin.app.telegram.TelegramToolPort(session.telegram, telegramEngine),
            search = { query -> session.retriever.retrieve(query, limit = 6) },
        )
    }
    val chat = remember(session) { ChatController(session, scope, toolRunner) }
    val cards = remember(session) { CardsController(session, scope) }
    val capture = remember(session) { CaptureController(appContext, session, scope) }
    // The only bridge between two tabs (D-095): a question written by the Telegram screen arrives in the
    // chat tab already asked, with the tapped message pinned as context. No shared mutable session state.
    val telegram = remember(session) {
        TelegramController(session, appContext.filesDir, scope) { question, pinned ->
            chat.askNow(question, pinned)
            showTelegram = false
            tab = Tab.CONVERSATIONS
        }
    }
    val models = remember(session) { ModelsController(session, scope, session.models.modelsDir) }

    // Deliberately no DisposeEffect that shuts TDLib down (D-086): the client is process-scoped, and a
    // database closed while TDLib is still writing is what turned the next launch into a logout.

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = {
                            tab = entry
                            // Each tab reads stores the others write; refresh on entry instead of
                            // showing a number from whenever the screen was first composed.
                            when (entry) {
                                Tab.MEMORY -> cards.refresh()
                                Tab.RECORD -> capture.refresh()
                                Tab.CONVERSATIONS -> { chat.refresh(); telegram.refresh() }
                                Tab.SETTINGS -> models.refresh()
                                else -> Unit
                            }
                        },
                        icon = { Text(entry.glyph) },
                        label = { Text(entry.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    session = session,
                    onAsk = { q -> chat.askNow(q); showTelegram = false; tab = Tab.CONVERSATIONS },
                    onOpenRecord = { tab = Tab.RECORD },
                    onOpenTelegram = { showTelegram = true; tab = Tab.CONVERSATIONS },
                    onOpenMemory = { tab = Tab.MEMORY },
                )
                Tab.MEMORY -> MemoryScreen(cards, onOpenModels = { tab = Tab.SETTINGS })
                Tab.RECORD -> CaptureScreen(capture)
                Tab.CONVERSATIONS -> if (showTelegram) TelegramScreen(telegram) else ChatScreen(chat)
                Tab.SETTINGS -> SettingsScreen(graph, session, models, chat.models.size, chat.loadedModelId) {
                    chat.refresh()
                    cards.refresh()
                    telegram.refresh()
                    models.refresh()
                }
            }
        }
    }
}

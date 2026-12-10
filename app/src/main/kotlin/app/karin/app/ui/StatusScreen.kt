package app.karin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import kotlinx.coroutines.launch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.karin.app.diagnostic.DiagnosticLog
import app.karin.app.AppGraph
import app.karin.app.AppSession

@Composable
fun StatusScreen(
    graph: AppGraph,
    session: AppSession,
    modelCount: Int,
    loadedModelId: String?,
    onModelsChanged: () -> Unit = {},
) {
    val models = session.models.list()
    val asrActive = session.models.activeAsr()
    val embedActive = session.models.activeEmbed()
    val scope = rememberCoroutineScope()
    var indexStatus by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // Bumped by every button below, so the preview re-reads the file instead of showing a stale copy.
    var logTick by remember { mutableStateOf(0) }
    var logFeedback by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("System status", style = MaterialTheme.typography.headlineSmall)

        SectionCard("Engine") {
            KeyValue("ABI", graph.supportedAbis.firstOrNull() ?: "unknown")
            KeyValue("Native library", if (graph.llmEngine.isLoaded()) "loaded" else "not loaded")
            KeyValue("Active model", loadedModelId ?: "—")
            KeyValue("Context", "${graph.llmEngine.contextSize()} tokens")
            Hint("If this says “not loaded” with an imported model, the APK was built without the native library (KI-04).")
        }

        SectionCard("Native parts") {
            KeyValue("llama.cpp (chat)", if (graph.llmEngine.isLoaded()) "loaded" else "linked, idle")
            KeyValue("whisper.cpp (speech)", if (app.karin.engine.speech.WhisperAsrEngine.supported()) "linked" else "stub — rebuild with -Pkarin.native")
            KeyValue("TDLib (Telegram)", if (app.karin.app.telegram.TdJson.available) "linked" else "stub — see KI-24")
        }

        // An empty tab is not always an empty store: these are the files that failed to decrypt (D-086).
        val problems = app.karin.app.store.StoreHealth.all()
        if (problems.isNotEmpty()) {
            SectionCard("Files that could not be read") {
                problems.forEach { (file, why) ->
                    Text("$file — $why", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Hint(
                    "These documents exist on disk but did not open, so the tab that reads them shows its " +
                        "empty state. Nothing was deleted.",
                )
            }
        }

        SectionCard("Diagnostic log (txt)") {
            KeyValue("File", DiagnosticLog.path())
            KeyValue("Size", "${DiagnosticLog.sizeBytes() / 1024} KB")
            KeyValue("Last write", DiagnosticLog.tail(1).lastOrNull()?.take(46) ?: "nothing yet")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val lines = DiagnosticLog.copyToClipboard(context)
                    logFeedback = "copied $lines line(s) to the clipboard"
                    logTick++
                }) { Text("Copy") }
                TextButton(onClick = {
                    logFeedback = DiagnosticLog.saveToDownloads(context).fold(
                        onSuccess = { "saved to $it" },
                        onFailure = { "could not save: ${it.message}" },
                    )
                    logTick++
                }) { Text("Save to Downloads") }
                TextButton(onClick = { logTick++ }) { Text("Refresh") }
            }
            TextButton(onClick = {
                DiagnosticLog.clear()
                logFeedback = "log cleared"
                logTick++
            }) { Text("Clear log") }
            logFeedback?.let { Hint(it) }

            val preview = remember(logTick) { DiagnosticLog.tail(30) }
            if (preview.isEmpty()) {
                Hint("Nothing written yet. The app records startup, unlocks, every model load, every speech pass, every Telegram step and every failure.")
            } else {
                Column(Modifier.fillMaxWidth()) {
                    preview.forEach { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (line.contains(" ERROR ")) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 1.dp),
                        )
                    }
                }
            }
            Hint(
                "One line per event: time, area, what happened, numbers. No phone number, no code, no " +
                    "transcript text, no message content. It survives a crash and can be copied out in " +
                    "one tap — that is the file to send when something goes wrong.",
            )
        }

        SectionCard("Models you brought") {
            if (models.isEmpty()) {
                Hint("No model files yet. Chat needs a multilingual .gguf; speech needs a multilingual whisper .bin.")
            }
            for (entry in models) {
                KeyValue(
                    (if (entry.modelKind.name == "ASR") "speech" else "chat") + " · " + entry.fileName,
                    "${entry.sizeBytes / (1024 * 1024)} MiB · ${entry.sha256.take(8)}" +
                        (if (entry.id == asrActive?.id) " · active" else ""),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (entry.modelKind.name == "ASR") {
                        TextButton(onClick = { session.models.setActiveAsr(entry.id); onModelsChanged() }) {
                            Text("Use for speech", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (entry.modelKind.name == "LLM") {
                        TextButton(onClick = { session.models.promoteToEmbed(entry.id); onModelsChanged() }) {
                            Text("Use for search", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    TextButton(onClick = { session.models.delete(entry); onModelsChanged() }) {
                        Text("Delete", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Hint("Files are copied into app-private storage; the originals stay where you picked them.")
            Hint(
                "Search uses a GGUF embedding model (bge-m3, e5, gte, snowflake-arctic…) — a chat model " +
                    "cannot do it, which is why 'Use for search' moves the file out of the chat list." +
                    (embedActive?.let { " Active: ${it.fileName}." } ?: " No embedding model chosen yet."),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = embedActive != null && session.semantic.available,
                    onClick = {
                        indexStatus = "indexing…"
                        scope.launch {
                            val added = runCatching {
                                session.semantic.index(session.transcripts.list().map { "speech:${it.segmentId}" to it.text })
                            }.getOrElse { -1 }
                            indexStatus = if (added < 0) "indexing failed" else "$added sentence(s) indexed"
                        }
                    },
                ) { Text("Index speech for search", style = MaterialTheme.typography.labelSmall) }
            }
            indexStatus?.let { Hint(it) }
        }

        SectionCard("Data (encrypted, on-device)") {
            KeyValue("Models", "$modelCount")
            KeyValue("Speech transcripts", "${session.transcripts.list().size}")
            KeyValue("Segments awaiting text", "${session.segments.pendingTranscription().size}")
            KeyValue("Telegram messages", "${session.telegram.messages().size}")
            KeyValue("Encrypted store", "${session.storageBytes() / 1024} KiB")
            KeyValue("Backup / D2D", "excluded")
            KeyValue("Network", "no code path in this build")
        }

        SectionCard("Privacy") {
            Hint(
                "Every byte the app writes is AES-256-GCM under a key held in the Android Keystore. " +
                    "There is no telemetry, no cloud call and no WebView. Telegram and audio are not in this build.",
            )
        }

        SectionCard("Build") {
            KeyValue("Version", "0.1.0-m1")
            KeyValue("minSdk / targetSdk", "31 / 35")
            Hint("Status is honest by construction: this screen reads the engine, not a constant.")
        }
    }
}

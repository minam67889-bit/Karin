package app.karin.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.karin.app.model.ModelEntry
import app.karin.app.model.ModelKind
import app.karin.app.model.ModelsController

/**
 * Models (D-081). Three kinds, three different files, and the screen has to make that obvious:
 *
 * * **chat** — a multilingual `.gguf`; without it the Chat tab can only say "import a model".
 * * **speech** — a whisper `ggml-*.bin`; without it recordings stay audio.
 * * **embedding** — a `.gguf` sentence model (bge/e5/nomic); it is what makes search cross fa/en.
 *
 * Each card states where to get it, accepts a file, or downloads from a pasted https link, because
 * "figure out where to put the file" was the most confusing part of the app.
 */
@Composable
fun ModelsScreen(controller: ModelsController) {
    var pickerTarget by remember { mutableStateOf<ModelKind?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val target = pickerTarget
        if (uri != null && target != null) controller.import(uri)
        pickerTarget = null
    }

    fun pick(kind: ModelKind) {
        pickerTarget = kind
        picker.launch(arrayOf("*/*"))
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("Models", style = MaterialTheme.typography.headlineSmall)
            Hint(
                "Nothing is bundled: these files are large and their licences are between you and their " +
                    "authors. Each one is copied into private app storage, so the original can be deleted.",
            )
        }
        controller.notice?.let { item { Hint(it) } }

        // "Nothing is clear about model loading" was the complaint; this card answers the three
        // questions in order: which file, when it loads, and did it work (D-085).
        item {
            SectionCard("How loading works") {
                KeyValue("Active chat model", controller.chat.firstOrNull { it.id == controller.activeChatId }?.fileName ?: "none chosen")
                KeyValue("Active speech model", controller.speech.firstOrNull { it.id == controller.activeSpeechId }?.fileName ?: "none chosen")
                KeyValue("Free heap", if (controller.freeHeapMb >= 0) "${controller.freeHeapMb} MB" else "unknown")
                controller.loadReport?.let { report ->
                    Text(
                        report,
                        color = if (report.startsWith("model loaded")) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                KeyValue("Segments waiting for text", controller.pendingSpeech.toString())
                controller.transcribeReport?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.testSpeechModel() }, enabled = !controller.loadingSpeech) {
                        Text(if (controller.loadingSpeech) "opening…" else "Open speech model (test only)")
                    }
                }
                Button(
                    onClick = { controller.transcribeOneWindow() },
                    enabled = !controller.transcribing && controller.pendingSpeech > 0,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (controller.transcribing) "transcribing…"
                        else "Transcribe one window now (${controller.pendingSpeech} waiting)",
                    )
                }
                Hint(
                    "Two different things, and the first is fast: opening the file (hundreds of milliseconds) " +
                        "proves whisper can read it; converting speech is the slow part and is what produces " +
                        "text. Nothing is loaded at startup — the chat model loads on your first message, the " +
                        "speech model on the buttons here, on “Transcribe now”, or when the hourly queue runs.",
                )
            }
        }
        controller.importProgress?.let { item { Hint("importing… ${(it * 100).toInt()}%") } }
        controller.downloadingName?.let { name ->
            val pct = controller.downloadProgress?.let { " · ${(it * 100).toInt()}%" } ?: ""
            item { Hint("downloading $name$pct") }
        }

        item {
            ModelGroup(
                title = "Chat model (.gguf)",
                why = "The brain. It must be multilingual: a small English-first model answers Persian badly, " +
                    "and Persian needs training on Persian.",
                where = "e.g. huggingface.co/Qwen/Qwen2.5-7B-Instruct-GGUF → qwen2.5-7b-instruct-q4_k_m.gguf  ·  " +
                    "or Gemma-2-9B-it Q4_K_M. 4–6 GB of RAM is the practical limit on a phone.",
                entries = controller.chat,
                activeId = controller.activeChatId,
                controller = controller,
                onPick = { pick(ModelKind.LLM) },
                downloadHint = "https://huggingface.co/…/qwen2.5-7b-instruct-q4_k_m.gguf",
            )
        }

        item {
            ModelGroup(
                title = "Speech model (whisper .bin)",
                why = if (controller.whisperLinked) {
                    "Turns recordings into text. Multilingual only — `.en` files are refused because they " +
                        "produce confident nonsense on Persian."
                } else {
                    "This build linked the whisper stub, so speech cannot be transcribed at all. " +
                        "Rebuild with -Pkarin.native=true."
                },
                where = "ggml-base.bin (~140 MB, fast) or ggml-large-v3-turbo.bin (~1.6 GB, accurate) from " +
                    "huggingface.co/ggerganov/whisper.cpp.",
                entries = controller.speech,
                activeId = controller.activeSpeechId,
                controller = controller,
                onPick = { pick(ModelKind.ASR) },
                downloadHint = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin",
            )
        }

        item {
            ModelGroup(
                title = "Embedding model (.gguf)",
                why = if (controller.embedLinked) {
                    "Makes search cross languages: it finds «امضا نکردم» when you ask about «قرارداد». " +
                        "Optional — without it search falls back to shared words."
                } else {
                    "The native embedding path is not in this build; search uses words only."
                },
                where = "bge-m3 or nomic-embed-text in GGUF, e.g. huggingface.co/CompendiumLabs/bge-m3-gguf " +
                    "(~600 MB at Q4).",
                entries = controller.embedding,
                activeId = controller.activeEmbedId,
                controller = controller,
                onPick = { pick(ModelKind.EMBED) },
                downloadHint = "https://huggingface.co/…/bge-m3-q4_k_m.gguf",
            )
        }

        item {
            Hint(
                "After adding a model, the tabs use it immediately: Chat picks the newest chat model, " +
                    "Record transcribes with the chosen speech model, and Memory search uses the embedding " +
                    "model once the index is rebuilt.",
            )
        }
    }
}

@Composable
private fun ModelGroup(
    title: String,
    why: String,
    where: String,
    entries: List<ModelEntry>,
    activeId: String?,
    controller: ModelsController,
    onPick: () -> Unit,
    downloadHint: String,
) {
    SectionCard(title) {
        Hint(why)
        Hint(where)

        if (entries.isEmpty()) {
            Text("no file yet", style = MaterialTheme.typography.labelSmall)
        }
        for (entry in entries) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.fileName + if (entry.id == activeId) "  · in use" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "${entry.sizeBytes / (1024 * 1024)} MiB · ${entry.sha256.take(10)}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                TextButton(onClick = { controller.use(entry) }) {
                    Text("Use", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = { controller.delete(entry) }) {
                    Text("Delete", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onPick) { Text("Import file") }
        }

        var url by remember { mutableStateOf("") }
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("…or paste an https link") },
            placeholder = { Text(downloadHint, style = MaterialTheme.typography.labelSmall) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { controller.download(url, fallbackName = "model.gguf") },
            enabled = url.startsWith("https://") && controller.downloadProgress == null,
        ) { Text("Download") }
    }
}

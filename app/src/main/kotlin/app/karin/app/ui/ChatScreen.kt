package app.karin.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.karin.app.chat.ChatController

@Composable
fun ChatScreen(controller: ChatController) {
    val input = controller.draft
    var menuOpen by remember { mutableStateOf(false) }
    var cloudOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importModel(uri, uri.lastPathSegment)
    }

    val conversation = controller.current
    val messages = conversation?.messages.orEmpty()

    LaunchedEffect(messages.size, controller.streamingText) {
        if (messages.isNotEmpty() || controller.streamingText.isNotEmpty()) {
            val last = messages.size - 1 + if (controller.streamingText.isNotEmpty()) 1 else 0
            runCatching { listState.animateScrollToItem(last.coerceAtLeast(0)) }
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // ── model row ────────────────────────────────────────────────────────────
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            controller.usingCloud -> "☁ " + controller.cloudModel
                            controller.selectedModel != null -> controller.selectedModel?.id?.take(28).orEmpty()
                            else -> "Import a .gguf model"
                        },
                        maxLines = 1,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    controller.models.forEach { model ->
                        DropdownMenuItem(
                            text = { Text("${model.id}  ·  ${model.template}") },
                            onClick = { controller.selectModel(model.id); menuOpen = false },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("＋ Import .gguf from storage") },
                        onClick = { menuOpen = false; picker.launch(arrayOf("*/*")) },
                    )
                    DropdownMenuItem(
                        text = { Text("New conversation") },
                        onClick = { menuOpen = false; controller.newConversation() },
                    )
                }
            }
            TextButton(onClick = { controller.newConversation() }) { Text("New") }
        }

        // ── cloud model (D-093) ──────────────────────────────────────────────────
        TextButton(onClick = { cloudOpen = !cloudOpen }, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(if (controller.usingCloud) "☁ answers come from ${controller.cloudModel}" else "☁ use a cloud model")
        }
        if (cloudOpen) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = controller.cloudUrl,
                    onValueChange = { controller.editCloudUrl(it) },
                    label = { Text("Worker address") },
                    placeholder = { Text("https://…workers.dev") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = controller.cloudKey,
                    onValueChange = { controller.editCloudKey(it) },
                    label = { Text("API key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = controller.cloudModel,
                    onValueChange = { controller.editCloudModel(it) },
                    label = { Text("Model") },
                    placeholder = { Text("karin-chat · karin-fast · karin-deep") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.applyCloud(true) }) { Text("Use the cloud") }
                    OutlinedButton(onClick = { controller.applyCloud(false) }) { Text("Use this phone") }
                }
                TextButton(onClick = { controller.testCloud() }) { Text("Test cloud") }
                // The consent switch (D-100). Off by default; the model cannot ask this phone for anything
                // until it is on, and the sentence under it says exactly what "on" means.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = controller.toolsAllowed, onCheckedChange = { controller.setToolsAllowed(it) })
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(
                            if (controller.toolsAllowed) "The assistant may use tools" else "The assistant may not use tools",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Hint(
                            if (controller.toolsAllowed)
                                "It can ask this phone to list your Telegram chats, read the newest messages of " +
                                    "one chat, or search your memory. The data stays here — only the text a tool " +
                                    "returns is sent back as part of the answer, and every call is written to the log."
                            else
                                "Turn this on to let the assistant read a Telegram chat or search your memory when " +
                                    "you ask about something that is not already in the prompt. Nothing is shared " +
                                    "until you do.",
                        )
                    }
                }
                controller.cloudStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Hint(
                    "Your question, the retrieved context and the recent history go to your worker, and the " +
                        "answer streams back word by word. Karin stores nothing there and the key stays in this " +
                        "app's encrypted settings. If the cloud fails you see the reason — never a worse answer " +
                        "from the phone that would look the same.",
                )
            }
        }

        controller.importProgress?.let { Hint("importing… ${(it * 100).toInt()}%") }
        controller.status?.let { Hint(it) }
        // What the last answer was built from. An empty list is shown as such: an unsourced answer
        // should look unsourced (D-073).
        if (!controller.busy && controller.streamingText.isEmpty() && controller.sources.isNotEmpty()) {
            Hint("context: " + controller.sources.take(6).joinToString(" · "))
        }
        controller.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp))
        }

        // ── messages ─────────────────────────────────────────────────────────────
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty() && controller.streamingText.isEmpty()) {
                item {
                    Text(
                        "Nothing yet.\n\n" +
                            "1) Get a chat model — a multilingual GGUF, e.g. Qwen2.5-7B-Instruct Q4_K_M or " +
                            "Gemma-2-9B-it Q4_K_M (Persian needs a model that was trained on it; small English-first " +
                            "models answer in broken Persian).\n" +
                            "2) Import the .gguf from storage.\n" +
                            "3) Import a multilingual whisper .bin (ggml-base or ggml-large-v3-turbo) so recordings " +
                            "become text.\n" +
                            "4) Ask something. Answers are built from your own cards, recordings and Telegram sync, " +
                            "and the sources are listed under each reply.\n\n" +
                            "Everything runs on this phone; there is no network path in this build.",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
            items(messages) { message ->
                val isUser = message.role == "user"
                Box(
                    Modifier.fillMaxWidth(),
                    contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isUser) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                            )
                            .padding(10.dp)
                            .fillMaxWidth(0.92f),
                    ) {
                        Text(message.text, style = MaterialTheme.typography.bodyMedium)
                        if (!isUser && message.completionTokens > 0) {
                            Text(
                                "${message.completionTokens} tok · ${message.tokensPerSecond} tok/s",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (controller.streamingText.isNotEmpty()) {
                item {
                    Column(
                        Modifier.clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(10.dp).fillMaxWidth(0.92f),
                    ) {
                        Text(controller.streamingText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // ── input ────────────────────────────────────────────────────────────────
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = controller::onDraft,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask…") },
                maxLines = 4,
            )
            if (controller.busy) {
                Button(onClick = { controller.stop() }) { Text("Stop") }
            } else {
                Button(
                    enabled = input.isNotBlank() && (controller.usingCloud || controller.selectedModel != null),
                    onClick = { controller.send(input) },
                ) { Text("Send") }
            }
        }
    }
}

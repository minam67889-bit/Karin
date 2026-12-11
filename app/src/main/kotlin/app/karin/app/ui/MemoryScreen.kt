package app.karin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.karin.app.memory.Card
import app.karin.app.memory.CardsController

private val KINDS = listOf("NOTE", "FACT", "PERSON", "DECISION", "IDEA")

@Composable
fun MemoryScreen(controller: CardsController, onOpenModels: () -> Unit = {}) {
    var kind by remember { mutableStateOf("NOTE") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var core by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        OutlinedTextField(
            value = controller.query,
            onValueChange = controller::search,
            label = { Text("Search memory (fa/en)") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            singleLine = true,
        )

        // Speech is the part that arrives by itself, and it is the part that stays empty when the model
        // is not loaded. Saying why here is the difference between "broken" and "waiting" (D-085).
        if (controller.transcripts.isEmpty() && controller.cards.isEmpty()) {
            Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Nothing in memory yet", style = MaterialTheme.typography.titleSmall)
                    Hint(
                        "Typed cards go in with the box below. Speech needs whisper: " +
                            "${controller.pendingSpeech} segment(s) of audio are waiting and " +
                            "whisper is ${controller.speechPhase}.",
                    )
                    controller.speechProblem?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onOpenModels) { Text("Open Models to check the speech model") }
                }
            }
        }

        Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KINDS.forEach { k ->
                        AssistChip(onClick = { kind = k }, label = { Text(k, style = MaterialTheme.typography.labelSmall) })
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Details (optional)") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = core, onCheckedChange = { core = it })
                    Column(Modifier.weight(1f)) {
                        Text("Always in the prompt (core)", style = MaterialTheme.typography.bodySmall)
                        Hint("Keep this to short, durable facts. Budget: ~1200 characters.")
                    }
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = {
                            controller.add(kind, title, body, core)
                            title = ""; body = ""; core = false
                        },
                    ) { Text("Save") }
                }
            }
        }

        if (controller.query.isNotBlank()) {
            Hint("${controller.hits.size} match(es) across cards, speech and Telegram")
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(controller.hits) { hit ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(hit.sourceLabel, style = MaterialTheme.typography.labelSmall)
                            Text(hit.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            return@Column
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            FilterChip(selected = !controller.showSpeech, onClick = { controller.showCards() }, label = { Text("Cards") })
            FilterChip(
                selected = controller.showSpeech,
                onClick = { controller.showTranscripts() },
                label = { Text("Speech (${controller.transcripts.size})") },
            )
        }
        if (controller.showSpeech) {
            Hint("What the microphone heard, as whisper transcribed it. The audio is already deleted.")
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(controller.transcripts) { record ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(TranscriptFormat.header(record), style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = { controller.deleteTranscript(record.segmentId) }) {
                                    Text("Delete", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                            Text(record.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            return@Column
        }
        Hint(
            "${controller.cards.size} cards · ${controller.coreCount} core · ${controller.transcripts.size} speech · " +
                "stored encrypted on this device",
        )
        if (controller.transcripts.isEmpty()) {
            TextButton(onClick = onOpenModels) {
                Text("No speech transcribed yet — add a speech model", style = MaterialTheme.typography.labelSmall)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(controller.visible) { card -> CardRow(card, controller) }
        }
    }
}

/** Timestamp + detected language, the two things that make a transcript checkable. */
object TranscriptFormat {
    private val fmt = java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US)

    fun header(record: app.karin.app.speech.TranscriptRecord): String {
        val lang = record.language?.let { " · $it" } ?: " · mixed"
        val seconds = ((record.endMs - record.startMs) / 1000).coerceAtLeast(0)
        // The date is the wall clock when we know it; startMs alone is an offset into a session (D-091).
        val at = if (record.recordedAtEpochMs > 0) record.recordedAtEpochMs else record.startMs
        return fmt.format(java.util.Date(at)) + lang + " · ${seconds}s"
    }
}

@Composable
private fun CardRow(card: Card, controller: CardsController) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(card.kind.lowercase() + if (card.core) " · core" else "", style = MaterialTheme.typography.labelSmall)
            }
            if (card.body.isNotBlank()) Text(card.body, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { controller.toggleCore(card) }) {
                    Text(if (card.core) "Unpin" else "Pin to prompt", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = { controller.delete(card) }) {
                    Text("Delete", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

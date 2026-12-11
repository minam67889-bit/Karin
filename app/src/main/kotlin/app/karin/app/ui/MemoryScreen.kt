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
                    TranscriptRow(record, controller)
                }
            }
            return@Column
        }
        Hint(
            buildString {
                append("${controller.cards.size} cards · ${controller.coreCount} core · ${controller.transcripts.size} speech")
                val tally = controller.speakerTally
                val accuracy = tally.accuracy
                if (accuracy != null) {
                    append(" · voice labels right ${"%.0f".format(accuracy * 100)}% of the time (${tally.agreed}/${tally.auto})")
                }
                append(" · stored encrypted on this device")
            },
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

/**
 * One transcript, with the two things the owner asked for (D-094): he can correct the text, and when the
 * three decodes disagreed he can pick a different one instead of being handed the app's guess.
 *
 * The edit is local state inside the row until Save: a half-typed correction must survive a re-composition
 * without being written to the store on every keystroke.
 */
@Composable
private fun TranscriptRow(
    record: app.karin.app.speech.TranscriptRecord,
    controller: CardsController,
) {
    var editing by remember(record.segmentId) { mutableStateOf(false) }
    var draft by remember(record.segmentId, record.text) { mutableStateOf(record.text) }
    var variants by remember(record.segmentId) { mutableStateOf(false) }
    var naming by remember(record.segmentId) { mutableStateOf(false) }
    var nameDraft by remember(record.segmentId, record.speaker) { mutableStateOf(record.speaker.orEmpty()) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(TranscriptFormat.header(record), style = MaterialTheme.typography.labelSmall)
                Row {
                    if (record.edited) {
                        Text(
                            "edited",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 10.dp, end = 6.dp),
                        )
                    }
                    TextButton(onClick = { editing = !editing; draft = record.text }) {
                        Text(if (editing) "Cancel" else "Edit", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { controller.deleteTranscript(record.segmentId) }) {
                        Text("Delete", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (editing) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Correct the text") },
                    maxLines = 6,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            controller.editTranscript(record.segmentId, draft)
                            editing = false
                        },
                        enabled = draft.isNotBlank() && draft.trim() != record.text,
                    ) { Text("Save") }
                    TextButton(onClick = { draft = record.text }) { Text("Reset") }
                }
                Text(
                    "Saving replaces the words the model produced, and the search index is rebuilt for the new text.",
                    style = MaterialTheme.typography.labelSmall,
                )
            } else {
                Text(record.text, style = MaterialTheme.typography.bodySmall)
            }

            // Who was speaking (D-096). A guess is shown as a guess — "Ali (auto)" — because a name attached
            // to someone's private words is a factual claim, and the owner is the only one who can settle it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { naming = !naming; nameDraft = record.speaker.orEmpty() }) {
                    Text(
                        when {
                            record.speaker.isNullOrBlank() && record.voice.isEmpty() -> "voice: not analysed"
                            record.speaker.isNullOrBlank() -> "voice: unknown — name it"
                            record.speakerAuto -> "voice: ${record.speaker} (auto)"
                            else -> "voice: ${record.speaker}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (record.speakerAuto) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (record.speakerAuto) {
                    Text("guessed", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (naming) {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Who is this?") },
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(
                        onClick = { controller.nameSpeaker(record, nameDraft); naming = false },
                        enabled = nameDraft.trim() != record.speaker.orEmpty(),
                    ) { Text("Save") }
                    TextButton(onClick = { nameDraft = "me"; controller.nameSpeaker(record, "me"); naming = false }) {
                        Text("This is me", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { nameDraft = ""; controller.nameSpeaker(record, ""); naming = false }) {
                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Text(
                    "Saving also teaches this voice a little; the audio itself was already deleted, so nothing " +
                        "new is kept.",
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            // Only present when more than one decode ran and they did not agree; otherwise there is no
            // choice to offer and the row stays quiet.
            if (record.alternatives.isNotEmpty()) {
                TextButton(onClick = { variants = !variants }) {
                    Text(
                        if (variants) "Hide the other decodes" else "Other decodes (${record.alternatives.size})",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                record.uncertainty?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
                if (variants) {
                    record.alternatives.forEach { alternative ->
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                "${alternative.pass} · score ${"%.2f".format(alternative.score)}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Text(alternative.text, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { controller.chooseTranscriptVariant(record.segmentId, alternative.pass) }) {
                                Text("Use this text", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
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

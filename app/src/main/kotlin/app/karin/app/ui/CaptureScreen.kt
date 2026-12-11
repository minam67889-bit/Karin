package app.karin.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.karin.app.capture.CaptureController
import app.karin.app.capture.SegmentRecord
import app.karin.app.speech.TranscriptionQueue
import app.karin.engine.speech.WhisperAsrEngine
import kotlinx.coroutines.delay

/**
 * The recording tab.
 *
 * D-087 reordered it. The owner could not find the transcription controls at all: the tab is taller than
 * the screen and it was a plain `Column`, so everything below the fold was clipped with no way to scroll
 * to it. It is now a `LazyColumn` — everything scrolls — and **Speech → text is the first card**, above
 * the diagnostics. A control that exists but cannot be found does not exist.
 */
@Composable
fun CaptureScreen(controller: CaptureController) {
    val context = LocalContext.current
    val state by controller.state.collectAsState()
    var micGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.RECORD_AUDIO)) }
    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                hasPermission(context, Manifest.permission.POST_NOTIFICATIONS),
        )
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        if (granted) controller.start()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
    }

    val transcription by controller.transcriptionProgress.collectAsState()

    // A pass can take a minute on two threads; a spinner with no clock looks stuck.
    val elapsed by produceState(0L, transcription.running, transcription.windows) {
        var seconds = 0L
        value = 0L
        while (transcription.running) {
            delay(1_000)
            seconds++
            value = seconds
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.running) {
                    Button(onClick = { controller.stop() }, modifier = Modifier.weight(1f)) { Text("Stop listening") }
                } else {
                    Button(
                        onClick = {
                            if (!micGranted) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            else controller.start()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Start listening") }
                }
                OutlinedButton(onClick = { controller.refresh() }) { Text("Refresh") }
            }
        }

        if (!micGranted || (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)) {
            item {
                if (!micGranted) {
                    TextButton(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                        Text("Grant microphone access")
                    }
                }
                if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    TextButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Grant notification access (the recording indicator needs it)")
                    }
                }
            }
        }

        // ── the action, first ────────────────────────────────────────────────────
        item {
            SectionCard("Speech → text") {
                Button(
                    onClick = {
                        if (transcription.running) controller.stopTranscription() else controller.transcribeNow()
                    },
                    enabled = transcription.running || controller.pendingTranscription > 0,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            transcription.running -> "Stop after this window (${transcription.windowIndex}/${transcription.windows})"
                            transcription.phase == "stopped" && controller.pendingTranscription > 0 ->
                                "Resume · ${controller.pendingTranscription} segment(s) still waiting"
                            transcription.phase == "done" && controller.pendingTranscription == 0 -> "Everything is converted"
                            controller.pendingTranscription > 0 -> "Transcribe now · ${controller.pendingTranscription} segment(s) waiting"
                            else -> "Nothing waiting — record something first"
                        },
                    )
                }

                // One line that answers "what is it doing right now?", in the same words the log uses.
                KeyValue("State", runStateText(transcription, elapsed, controller.pendingTranscription))
                if (transcription.running) {
                    Text(
                        "${transcription.windowIndex} of ${transcription.windows} window(s) done · ${elapsed}s elapsed",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                KeyValue("Segments waiting (audio, no text)", controller.pendingTranscription.toString())
                KeyValue("Transcripts stored", controller.transcriptCount.toString())
                KeyValue("This pass", "converted ${transcription.done} · failed ${transcription.failed}")
                if (controller.parked > 0) {
                    KeyValue("Parked after 3 tries", controller.parked.toString())
                    TextButton(onClick = { controller.retryParked() }) {
                        Text("Try the parked ones again")
                    }
                    Hint("These were attempted three times and gave nothing readable; their audio is still on disk.")
                }
                controller.transcriptionMessage?.let { Hint(it) }

                // The receipt. Every app the owner knows shows one; without it "finished" and "never
                // started" look identical the moment the tab is recreated (D-090).
                controller.lastRun?.let { run ->
                    val when_ = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(run.atMs))
                    Text(
                        "Last run $when_ · ${run.converted} converted · ${run.failed} failed · " +
                            "${run.parked} parked · ${run.durationMs / 1000}s" +
                            if (run.stoppedByOwner) " · stopped by you" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                transcription.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (controller.pendingTranscription == 0) {
                    Hint(
                        "Audio is written only while “Start listening” is on and somebody is talking. " +
                            "A pause ends a segment; segments shorter than ${controller.settings.minWindowMs / 1000}s " +
                            "are merged into one window before whisper sees them.",
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Switch(
                        checked = controller.settings.autoTranscribe,
                        onCheckedChange = { controller.setAutoTranscribe(it) },
                    )
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(if (controller.settings.autoTranscribe) "Hourly queue: on" else "Hourly queue: off")
                        Hint(
                            if (controller.settings.autoTranscribe)
                                "one small pass per hour, only when the battery is not low — this is what runs if you never press the button"
                            else "nothing converts unless you press the button above",
                        )
                    }
                }

                Text("Speed", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (controller.fastProfile) {
                        Button(onClick = { controller.setFastMode(true) }) { Text("Fast · 12 s · 4 threads") }
                    } else {
                        OutlinedButton(onClick = { controller.setFastMode(true) }) { Text("Fast · 12 s · 4 threads") }
                    }
                    if (!controller.fastProfile) {
                        Button(onClick = { controller.setFastMode(false) }) { Text("Careful") }
                    } else {
                        OutlinedButton(onClick = { controller.setFastMode(false) }) { Text("Careful") }
                    }
                }
                Hint(
                    "Fast halves the worst-case wait for one window and finishes before the phone gets as warm; " +
                        "Careful uses fewer threads for longer, which is only worth it on a charger.",
                )

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Switch(checked = controller.thorough, onCheckedChange = { controller.setThorough(it) })
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(if (controller.thorough) "Thorough: up to 3 decodes" else "Single decode (faster)")
                        Hint(
                            if (controller.thorough)
                                "Each window is decoded three ways — as recorded, with the language locked, and " +
                                    "with the level normalised — and the most confident one is kept. Costs up to " +
                                    "three times the time; the extra decodes appear in Memory if they disagree."
                            else
                                "The second and third decodes run by themselves only when the first looks unsure " +
                                    "(low confidence or high no-speech probability), so quiet or mumbled windows " +
                                    "still get a second chance without heating the phone.",
                        )
                    }
                }

                Text("Whisper language", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto", "fa", "en").forEach { option ->
                        val selected = controller.settings.language == option
                        if (selected) {
                            Button(onClick = { controller.setLanguage(option) }) { Text(option) }
                        } else {
                            OutlinedButton(onClick = { controller.setLanguage(option) }) { Text(option) }
                        }
                    }
                }
                Hint("Audio is deleted as soon as its text exists. Text then appears in Memory → Speech.")
            }
        }

        // ── the model behind it ──────────────────────────────────────────────────
        item {
            SectionCard("Speech model (whisper)") {
                KeyValue("Model", controller.speechModel)
                KeyValue("Native whisper", if (WhisperAsrEngine.supported()) "present in this APK" else "MISSING from this APK")
                KeyValue("State", phaseText(transcription))
                if (transcription.loadMs > 0) KeyValue("Last load took", "${transcription.loadMs} ms")
                if (transcription.freeHeapMb > 0) KeyValue("Free heap", "${transcription.freeHeapMb} MB")
                transcription.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.testServer() }, enabled = !transcription.running) {
                        Text(if (controller.usingServer) "Test server" else "Test model load")
                    }
                    TextButton(onClick = { controller.clearProgress() }) { Text("Clear counters") }
                }
                TextButton(onClick = { controller.logSnapshot() }) {
                    Text("Write these numbers to the log (Status → Diagnostic log)")
                }
                Hint(
                    "“Test model load” only opens the file — it converts nothing. Converting is the button at " +
                        "the top of this tab; loading taking a few hundred milliseconds is normal for a small " +
                        "model, and the pass itself is what takes the time.",
                )
            }
        }

        // ── where recognition actually happens (D-092) ───────────────────────────
        item {
            SectionCard("Recognition server (recommended)") {
                KeyValue(
                    "Now using",
                    if (controller.usingServer) "server · ${controller.settings.remote.host}" else "whisper on this phone",
                )
                OutlinedTextField(
                    value = controller.remoteUrl,
                    onValueChange = { controller.editRemoteUrl(it) },
                    label = { Text("Address") },
                    placeholder = { Text("http://1.2.3.4:8080") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = controller.remoteToken,
                    onValueChange = { controller.editRemoteToken(it) },
                    label = { Text("Token") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.applyServer(true) }) { Text("Use the server") }
                    OutlinedButton(onClick = { controller.applyServer(false) }) { Text("Use this phone") }
                }
                controller.serverStatus?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                Hint(
                    "The server runs a full-size model with noise reduction, so it hears «چه خبر» instead of " +
                        "«چه خاما» — and the phone only uploads one window (a few hundred KB) and waits, so it " +
                        "stays cool. If the server cannot be reached the window stays pending and says why; it " +
                        "never quietly falls back to the phone's whisper, because that is how wrong text got " +
                        "trusted before.",
                )
            }
        }

        item {
            SectionCard("Now") {
                KeyValue("Service", if (state.running) "listening" else "stopped")
                KeyValue("Segments this run", state.segments.toString())
                KeyValue("Level", "${state.levelDb.toInt()} dBFS" + if (state.inSpeech) "  ·  speech" else "")
                LevelBar(if (state.running) state.levelDb else -90.0)
                KeyValue("Room floor", "${state.noiseFloorDb.toInt()} dBFS")
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { openBatterySettings(context) }) {
                    Text("Allow background running (Huawei kills long sessions)")
                }
            }
        }

        item {
            SectionCard("On disk") {
                KeyValue("Speech stored", "${controller.speechMillis / 1000} s")
                KeyValue("Encrypted audio", "${controller.storageBytes / 1024} KB")
                KeyValue("Segments kept", controller.segments.size.toString())
                TextButton(onClick = { controller.purge() }) { Text("Apply retention (7 days)") }
                controller.message?.let { Hint(it) }
                Hint("Audio lives at most seven days untranscribed; a transcribed segment loses its audio immediately.")
            }
        }

        item {
            Text("Segments", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        if (controller.segments.isEmpty()) {
            item { Hint("No speech yet. Silence is never written to disk — only utterances become segments.") }
        }
        items(controller.segments, key = { it.id }) { record ->
            SegmentRow(record) { controller.delete(record.id) }
        }
    }
}

/**
 * One sentence for "what is whisper doing", covering every state the queue can be in (D-090): running,
 * finished, stopped by the owner, failed, and idle. The old version had no "finished" and no "stopped",
 * so a completed pass and a pass that never started printed the same thing.
 */
private fun runStateText(
    progress: TranscriptionQueue.Progress,
    elapsed: Long,
    pending: Int,
): String = when {
    progress.message?.startsWith("stopping") == true -> progress.message ?: "stopping…"
    progress.running && progress.phase == "loading" -> "opening ${progress.model ?: "the model"}…"
    progress.running -> "converting · window ${(progress.windowIndex + 1).coerceAtMost(progress.windows)} of ${progress.windows} · ${elapsed}s"
    progress.phase == "stopped" -> "stopped by you" + (progress.message?.let { " · $it" } ?: "")
    progress.phase == "done" || progress.phase == "idle" && progress.message != null ->
        progress.message ?: "finished"
    progress.phase == "failed" -> "failed" + (progress.error?.let { " — $it" } ?: "")
    progress.loadFailures > 0 -> "model not loaded (${progress.loadFailures} failed attempt(s))"
    pending > 0 -> "$pending segment(s) waiting — nothing running"
    else -> "idle — nothing waiting"
}

/** Kept for the model card, which reports the load state rather than the pass state. */
private fun phaseText(progress: TranscriptionQueue.Progress): String = when {
    progress.phase == "loading" -> "loading ${progress.model ?: "the model"}…"
    progress.phase == "transcribing" -> "transcribing ${progress.windows} window(s)"
    progress.phase == "failed" -> "failed" + (progress.error?.let { " — $it" } ?: "")
    progress.loadFailures > 0 -> "not loaded (${progress.loadFailures} failed attempt(s))"
    progress.loadMs > 0 -> "loaded and ready"
    else -> "not loaded yet"
}

@Composable
private fun SegmentRow(record: SegmentRecord, onDelete: () -> Unit) {
    SectionCard("${(record.endMs - record.startMs) / 1000.0} s · ${record.reason.lowercase().replace('_', ' ')}") {
        val minutes = record.startMs / 60_000
        val seconds = (record.startMs % 60_000) / 1000
        // Per-segment truth: converted, waiting, parked, or its audio is gone. "Something is not converted"
        // has to be answerable per row, not from a total (D-090).
        KeyValue(
            "Status",
            when {
                record.transcribed -> "converted" + (record.language?.let { " · $it" } ?: "")
                record.audioExpired -> "audio expired — cannot be converted any more"
                record.failedAttempts >= app.karin.app.capture.SegmentSpool.MAX_ATTEMPTS ->
                    "parked after ${record.failedAttempts} failed tries"
                record.failedAttempts > 0 -> "waiting · ${record.failedAttempts} failed try/tries"
                else -> "waiting"
            },
        )
        KeyValue("At", "+${minutes}m ${seconds}s of the session")
        KeyValue("Peak", "${record.peakDb.toInt()} dBFS")
        KeyValue("Size", if (record.audioExpired) "audio expired before transcription" else "${record.bytes / 1024} KB")
        TextButton(onClick = onDelete) { Text("Delete") }
    }
}

@Composable
private fun LevelBar(levelDb: Double) {
    val fraction = ((levelDb + 90.0) / 90.0).coerceIn(0.0, 1.0).toFloat()
    Box(
        Modifier.fillMaxWidth().height(8.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp)),
    ) {
        Box(
            Modifier.fillMaxWidth(fraction).height(8.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
        )
    }
}

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun openBatterySettings(context: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    runCatching { context.startActivity(direct) }
        .recoverCatching { context.startActivity(fallback) }
}

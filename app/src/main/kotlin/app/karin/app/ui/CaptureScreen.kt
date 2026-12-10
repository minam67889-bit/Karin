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
import androidx.compose.ui.Alignment
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.karin.app.capture.CaptureController
import app.karin.app.capture.SegmentRecord

/**
 * The recording tab. Everything here is either a permission the platform insists on, a live number
 * from the running service, or a real segment on disk — there is no decorative state.
 *
 * Transcription is deliberately absent: no ASR ships yet, and a "transcribe" button that does nothing
 * would be the exact placeholder this project forbids.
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

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {

        // ── controls ─────────────────────────────────────────────────────────────
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        TextButton(onClick = { openBatterySettings(context) }) {
            Text("Allow background running (Huawei kills long sessions)")
        }

        // ── live state ───────────────────────────────────────────────────────────
        SectionCard("Now") {
            KeyValue("Service", if (state.running) "listening" else "stopped")
            KeyValue("Segments this run", state.segments.toString())
            KeyValue("Level", "${state.levelDb.toInt()} dBFS" + if (state.inSpeech) "  ·  speech" else "")
            LevelBar(if (state.running) state.levelDb else -90.0)
            KeyValue("Room floor", "${state.noiseFloorDb.toInt()} dBFS")
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }

        SectionCard("On disk") {
            KeyValue("Speech stored", "${controller.speechMillis / 1000} s")
            KeyValue("Encrypted audio", "${controller.storageBytes / 1024} KB")
            KeyValue("Segments kept", controller.segments.size.toString())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { controller.purge() }) { Text("Apply retention (24 h)") }
            }
            controller.message?.let { Hint(it) }
            Hint("Audio is deleted the moment it is transcribed; until the speech engine ships, " +
                "segments stay encrypted for 24 h and are then purged.")
        }

        val transcription by controller.transcriptionProgress.collectAsState()
        SectionCard("What is happening") {
            val state = controller.state.collectAsState().value
            KeyValue(
                "Recorder",
                when {
                    !state.running -> "stopped"
                    state.inSpeech -> "hearing speech…"
                    else -> "listening (silence)"
                },
            )
            KeyValue(
                "Conversion",
                when {
                    !controller.settings.autoTranscribe -> "paused by you"
                    transcription.running -> "transcribing ${transcription.pending} window(s)"
                    controller.pendingTranscription > 0 -> "waiting for a quiet moment"
                    else -> "idle — nothing waiting"
                },
            )
            KeyValue("Speech model", controller.speechModel)
            KeyValue("Language", controller.settings.language)
            controller.lastTranscript?.let { last ->
                KeyValue("Last heard", if (last.length > 120) last.take(120) + "…" else last)
            } ?: Hint("No transcript yet.")
            controller.transcriptionMessage?.let { Hint(it) }
            TextButton(onClick = { controller.clearProgress() }) { Text("Clear counters") }
        }

        SectionCard("Speech → text") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = controller.settings.autoTranscribe, onCheckedChange = { controller.setAutoTranscribe(it) })
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(if (controller.settings.autoTranscribe) "Converting continuously" else "Paused — press to resume")
                    Hint(
                        if (controller.settings.autoTranscribe)
                            "every few seconds while nobody is talking; press the switch to stop"
                        else "nothing is transcribed until you resume",
                    )
                }
            }
            KeyValue("Waiting (audio, no text)", controller.pendingTranscription.toString())
            KeyValue("Transcripts stored", controller.transcriptCount.toString())
            KeyValue("This pass", "done ${transcription.done} · failed ${transcription.failed}")
            if (transcription.running) Hint("working… ${transcription.pending} window(s) left")
            controller.transcriptionMessage?.let { Hint(it) }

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
            Hint(
                "Auto is honest but noisy on short clips; if you mostly speak Persian, pick fa. " +
                    "Windows shorter than ${controller.settings.minWindowMs / 1000}s are merged before whisper sees them.",
            )
            Button(
                onClick = { controller.transcribeNow() },
                enabled = !transcription.running && controller.pendingTranscription > 0,
            ) { Text("Transcribe now") }
            if (controller.pendingTranscription == 0) {
                Hint("Nothing is waiting. New speech appears here a few seconds after you stop talking.")
            }
            Hint("Audio is deleted as soon as its text exists.")
        }

        Text("Segments", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (controller.segments.isEmpty()) {
            Hint("No speech yet. Silence is never written to disk — only utterances become segments.")
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(controller.segments, key = { it.id }) { record ->
                SegmentRow(record) { controller.delete(record.id) }
            }
        }
    }
}

@Composable
private fun SegmentRow(record: SegmentRecord, onDelete: () -> Unit) {
    SectionCard("${(record.endMs - record.startMs) / 1000.0} s · ${record.reason.lowercase().replace('_', ' ')}") {
        val minutes = record.startMs / 60_000
        val seconds = (record.startMs % 60_000) / 1000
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

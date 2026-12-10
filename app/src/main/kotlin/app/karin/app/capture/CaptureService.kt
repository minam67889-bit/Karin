package app.karin.app.capture

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.karin.app.KarinApplication
import app.karin.app.MainActivity
import app.karin.app.diagnostic.DiagnosticLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The foreground service that owns the microphone (D-066).
 *
 * Android rules this design obeys rather than fights:
 * * a microphone foreground service must be started while the app is visible (API 31+), so the UI
 *   starts it and a `BootReceiver` does not exist on purpose;
 * * the notification is not dismissible and not hideable — a recording the owner cannot see would be
 *   malware behaviour, not a feature;
 * * if the platform kills the service, capture stops; it does not silently restart later.
 */
class CaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var capture: PcmCapture? = null
    private var segmentsThisRun = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                return START_NOT_STICKY
            }
            else -> startCapture()
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        if (job != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            CaptureBus.fail("microphone permission not granted")
            stopSelf()
            return
        }
        DiagnosticLog.event("CAPTURE", "start requested")
        startForeground(NOTIF_ID, buildNotification("Listening — no speech yet"))

        val startedAt = SystemClock.elapsedRealtime()
        CaptureBus.update { it.copy(running = true, startedAtMs = startedAt, error = null, segments = 0) }

        job = scope.launch {
            val graph = (application as KarinApplication).graph
            val session = graph.unlock().getOrElse { error ->
                DiagnosticLog.error("CAPTURE", "could not unlock storage", error)
                CaptureBus.fail("could not unlock storage: ${error.message ?: "unknown"}")
                stopSelf()
                return@launch
            }
            val spool = session.segments
            spool.purge(System.currentTimeMillis(), DEFAULT_RETENTION_MS)

            val recorder = PcmCapture(
                spool = spool,
                onLevel = { levelDb, inSpeech, floorDb ->
                    CaptureBus.update {
                        it.copy(levelDb = levelDb, inSpeech = inSpeech, noiseFloorDb = floorDb)
                    }
                },
                onSegment = { record ->
                    segmentsThisRun++
                    DiagnosticLog.event(
                        "CAPTURE", "segment saved",
                        "ms" to (record.endMs - record.startMs), "bytes" to record.bytes,
                        "rate" to record.sampleRate, "peakDb" to record.peakDb.toInt(),
                    )
                    CaptureBus.update { it.copy(segments = segmentsThisRun, lastSegmentId = record.id) }
                    notify("Listening — $segmentsThisRun segment(s), last ${(record.endMs - record.startMs) / 1000}s")
                },
            )
            capture = recorder
            val result = recorder.run()
            capture = null
            result.exceptionOrNull()?.let {
                DiagnosticLog.error("CAPTURE", "recorder stopped with an error", it)
                CaptureBus.fail(it.message ?: "capture stopped")
            }
            CaptureBus.update { it.copy(running = false) }
            // Deliberately no whisper here (D-085). The old loop decoded while the microphone was
            // live, which is what made the phone hot and produced nothing the owner could see: the
            // transcription is now his button or the hourly worker, never a 30-second race.
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopCapture() {
        DiagnosticLog.event("CAPTURE", "stop requested", "segmentsThisRun" to segmentsThisRun)
        capture?.stop()
        job?.cancel()
        job = null
        CaptureBus.update { it.copy(running = false, inSpeech = false, levelDb = -90.0) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        capture?.stop()
        scope.cancel()
        CaptureBus.update { it.copy(running = false) }
        super.onDestroy()
    }

    private fun notify(text: String) {
        ContextCompat.getSystemService(this, NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        ContextCompat.getSystemService(this, NotificationManager::class.java)?.let { manager ->
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return@let
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Karin is listening"
                    setShowBadge(false)
                    enableVibration(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Karin is listening")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        const val ACTION_START = "app.karin.action.CAPTURE_START"
        const val ACTION_STOP = "app.karin.action.CAPTURE_STOP"
        private const val CHANNEL_ID = "capture"
        private const val NOTIF_ID = 41_001
        // Seven days, not one: if whisper has no model or the phone was in a drawer, a 24-hour rule
        // would delete speech nobody ever read. Expired audio leaves a visible gap in the record.
        private const val DEFAULT_RETENTION_MS = 7 * 24 * 60 * 60 * 1000L

        /** Seven days of untranscribed speech is the ceiling; the UI shows the real number. */
        const val RETENTION_MS = DEFAULT_RETENTION_MS

        fun start(context: Context) {
            val intent = Intent(context, CaptureService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CaptureService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}

package app.karin.app.capture

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.karin.app.KarinApplication
import app.karin.app.speech.TranscriptionQueue
import java.util.concurrent.TimeUnit

/**
 * Speech → text without the app being open (KI-30, D-078, D-085).
 *
 * The shape changed after the owner reported a warm phone and an empty Memory tab: the capture service
 * no longer decodes anything, and this worker is the *only* automatic path. It wakes up **hourly**, with
 * a battery constraint, and does **one** window — a bounded, unsurprising amount of work. Pressing
 * "Transcribe now" in the Record tab is still the way to get text in a minute.
 *
 * It unlocks the same encrypted store the UI does — there is no separate key path — so a device that
 * has never been unlocked cannot produce text, and WorkManager simply retries later.
 */
class TranscriptionWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? KarinApplication ?: return Result.failure()
        val session = app.graph.unlock().getOrElse { return Result.retry() }
        val settings = session.transcriptionSettings.get()
        if (!settings.autoTranscribe) {
            // The owner turned the hourly queue off; his button still works.
            session.transcription.release()
            return Result.success()
        }
        return try {
            val pending = session.transcription.pendingCount()
            if (pending == 0) {
                // Nothing to transcribe; keep the semantic index warm instead, which is the other
                // thing that falls behind when the app is never opened.
                if (session.semantic.available) {
                    session.semantic.index(session.transcripts.list().map { "speech:${it.segmentId}" to it.text })
                }
                session.transcription.release()
                Result.success()
            } else {
                // A failed load parks the queue for minutes instead of retrying every thirty seconds;
                // the worker just goes back to sleep and WorkManager calls again in an hour.
                val progress = session.transcription.transcribePending(maxWindows = TranscriptionQueue.WORKER_WINDOWS)
                session.transcription.release()
                setProgress(workDataOf(progress.done, progress.failed, session.transcription.pendingCount()))
                if (progress.failed > 0 && progress.done == 0) Result.retry() else Result.success()
            }
        } catch (t: Throwable) {
            Result.retry()
        }
    }

    private fun workDataOf(done: Int, failed: Int, pending: Int) = androidx.work.workDataOf(
        "done" to done,
        "failed" to failed,
        "pending" to pending,
    )

    companion object {
        const val NAME = "karin-transcription"

        /**
         * Hourly, as the owner asked: "I press it, the rest goes into hourly slots if I don't".
         * `UPDATE`, not `KEEP`, so an installed update actually changes an existing schedule.
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TranscriptionWorker>(1, TimeUnit.HOURS, 15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)   // a long whisper run on 5 % is not a feature
                        .build(),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Turns the hourly queue off without touching anything already transcribed. */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }

        /** One-off run, e.g. right after the owner stops a long recording. */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueue(
                androidx.work.OneTimeWorkRequestBuilder<TranscriptionWorker>()
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                    .build(),
            )
        }
    }
}

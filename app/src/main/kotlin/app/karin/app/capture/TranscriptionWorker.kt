package app.karin.app.capture

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.karin.app.KarinApplication
import java.util.concurrent.TimeUnit

/**
 * Speech → text without the app being open (KI-30, D-078).
 *
 * The capture service transcribes while it is running, but a phone that has been in a pocket since
 * boot, or a session stopped at night, leaves segments with audio and no text. This worker closes
 * that gap: periodic, constrained to "not low on battery", and it always reports what it managed.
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
                val progress = session.transcription.transcribePending(maxSegments = OUTPUT_DATA_MAX)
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
        private const val OUTPUT_DATA_MAX = 12

        /** Periodic, six-hourly, keeping the existing schedule across app restarts. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TranscriptionWorker>(6, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)   // a long whisper run on 5 % is not a feature
                        .setRequiresDeviceIdle(false)     // charging overnight is enough, no idle needed
                        .build(),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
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

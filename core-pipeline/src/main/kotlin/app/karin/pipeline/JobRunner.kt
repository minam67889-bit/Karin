package app.karin.pipeline

import kotlinx.coroutines.CancellationException

/**
 * Drains the journal (ADR-0014). One job at a time, with a lease, retries and a terminal state —
 * the whole point is that "the phone was killed" and "the model was not downloaded yet" look
 * different afterwards instead of both looking like "nothing happened".
 *
 * Rules that make it trustworthy:
 * * a stage with **no handler** fails immediately and is never retried: a missing implementation is a
 *   configuration fact, not a transient error;
 * * a handler that throws is retried with exponential backoff until [maxAttempts], then fails;
 * * cancelling the coroutine rewrites nothing — the lease expires and the job is reclaimed. A
 *   cancelled job must not be silently marked DONE.
 */
public fun interface StageHandler {
    public suspend fun run(job: Job)
}

public class JobRunner(
    private val store: JobStore,
    private val handlers: Map<Stage, StageHandler>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxAttempts: Int = 3,
    private val leaseMs: Long = 120_000,
    private val backoff: (attempt: Int) -> Long = { attempt -> 30_000L shl (attempt - 1).coerceIn(0, 5) },
) {

    public data class Outcome(val ran: Int = 0, val done: Int = 0, val retried: Int = 0, val failed: Int = 0) {
        public fun plus(other: Outcome): Outcome = Outcome(ran + other.ran, done + other.done, retried + other.retried, failed + other.failed)
    }

    /** Runs at most one job. Returns null when nothing was claimable (empty queue or all backing off). */
    public suspend fun runOnce(): JobState? {
        val now = clock()
        val job = store.claimNext(now, leaseMs) ?: return null
        val handler = handlers[job.stage]
        if (handler == null) {
            store.fail(job.id, CODE_NO_HANDLER, retryAtMs = null, nowMs = now)
            return JobState.FAILED
        }
        return try {
            handler.run(job)
            store.complete(job.id, clock())
            JobState.DONE
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val terminal = job.attempts >= maxAttempts
            val now2 = clock()
            store.fail(
                id = job.id,
                code = t::class.simpleName ?: CODE_ERROR,
                retryAtMs = if (terminal) null else now2 + backoff(job.attempts),
                nowMs = now2,
            )
            if (terminal) JobState.FAILED else JobState.QUEUED
        }
    }

    /** Used at process start: rows left RUNNING by a dead process are rescheduled, not lost. */
    public suspend fun recover(processStartMs: Long): Int = store.reconcileInterrupted(processStartMs)

    /** Runs until the queue is empty, the budget is spent, or a terminal failure appears. */
    public suspend fun drain(budget: Int = 32): Outcome {
        var outcome = Outcome()
        repeat(budget) {
            when (runOnce()) {
                null -> return outcome
                JobState.DONE -> outcome = outcome.plus(Outcome(ran = 1, done = 1))
                JobState.QUEUED -> outcome = outcome.plus(Outcome(ran = 1, retried = 1))
                JobState.FAILED -> return outcome.plus(Outcome(ran = 1, failed = 1))
                else -> Unit
            }
        }
        return outcome
    }

    public companion object {
        public const val CODE_NO_HANDLER: String = "NO_HANDLER"
        public const val CODE_ERROR: String = "ERROR"
    }
}

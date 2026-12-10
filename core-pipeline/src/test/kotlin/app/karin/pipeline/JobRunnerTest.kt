package app.karin.pipeline

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JobRunnerTest {

    private fun job(stage: Stage = Stage.TRANSCRIBE, target: String = "seg-1") =
        Job(id = "", stage = stage, targetKind = "segment", targetId = target, version = "v1", createdAtMs = 1_000)

    @Test
    fun `a handled job completes and is not claimed twice`() = runTest {
        val store = InMemoryJobStore()
        var ran = 0
        val runner = JobRunner(store, mapOf(Stage.TRANSCRIBE to StageHandler { ran++ }), clock = { 2_000 })
        store.enqueue(job())

        assertEquals(JobState.DONE, runner.runOnce())
        assertNull(runner.runOnce(), "a completed job must not be claimable again")
        assertEquals(1, ran)
        assertEquals(JobState.DONE, store.all().single().state)
    }

    @Test
    fun `a failing job is retried after backoff and then fails terminally`() = runTest {
        val store = InMemoryJobStore()
        var now = 1_000L
        var attemptsSeen = mutableListOf<Int>()
        val runner = JobRunner(
            store,
            mapOf(Stage.TRANSCRIBE to StageHandler { job -> attemptsSeen += job.attempts; error("model not loaded") }),
            clock = { now },
            maxAttempts = 2,
            backoff = { 5_000 },
        )
        store.enqueue(job())

        assertEquals(JobState.QUEUED, runner.runOnce())
        assertEquals(IllegalStateException::class.java.simpleName, store.all().single().lastErrorCode)

        // Still backing off: nothing is claimable until the clock passes retryAtMs.
        assertNull(runner.runOnce())
        now += 6_000
        assertEquals(JobState.FAILED, runner.runOnce())
        assertEquals(listOf(1, 2), attemptsSeen)
    }

    @Test
    fun `a stage with no handler fails at once and is never retried`() = runTest {
        val store = InMemoryJobStore()
        val runner = JobRunner(store, emptyMap(), clock = { 2_000 })
        store.enqueue(job(stage = Stage.DIARIZE))

        assertEquals(JobState.FAILED, runner.runOnce())
        val stored = store.all().single()
        assertEquals(JobRunner.CODE_NO_HANDLER, stored.lastErrorCode)
        assertEquals(1, stored.attempts)
        assertNull(runner.runOnce())
    }

    @Test
    fun `drain stops when the queue is empty and reports what it did`() = runTest {
        val store = InMemoryJobStore()
        val runner = JobRunner(
            store,
            mapOf(Stage.TRANSCRIBE to StageHandler { }),
            clock = { 2_000 },
        )
        repeat(3) { store.enqueue(job(target = "seg-$it")) }

        val outcome = runner.drain()
        assertEquals(3, outcome.ran)
        assertEquals(3, outcome.done)
        assertEquals(0, outcome.failed)
        assertNull(runner.runOnce())
    }
}

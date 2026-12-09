package app.karin.pipeline

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JobJournalTest {

    private fun job(stage: Stage = Stage.EXTRACT, target: String = "batch-1", version: String = "v1", priority: Int = 100) =
        Job(id = "", stage = stage, targetKind = "batch", targetId = target, version = version, priority = priority, createdAtMs = 1_000)

    @Test
    fun `enqueue is idempotent for the same stage-target-version`() = runTest {
        val store = InMemoryJobStore()
        val a = store.enqueue(job())
        val b = store.enqueue(job())
        assertEquals(a, b)
        assertEquals(1, store.all().size)
    }

    @Test
    fun `higher priority is claimed first`() = runTest {
        val store = InMemoryJobStore()
        store.enqueue(job(target = "low", priority = 200))
        store.enqueue(job(target = "high", priority = 10))
        val claimed = store.claimNext(nowMs = 2_000, leaseMs = 60_000)
        assertEquals("high", claimed?.targetId)
    }

    @Test
    fun `claimed job is not handed out twice`() = runTest {
        val store = InMemoryJobStore()
        store.enqueue(job())
        assertNotNull(store.claimNext(2_000, 60_000))
        assertNull(store.claimNext(2_000, 60_000))
    }

    @Test
    fun `failure with retry goes back to the queue`() = runTest {
        val store = InMemoryJobStore()
        val id = store.enqueue(job())
        store.claimNext(2_000, 60_000)
        store.fail(id, "LLM_TIMEOUT", retryAtMs = 9_000, nowMs = 2_100)

        assertNull(store.claimNext(nowMs = 5_000, leaseMs = 1_000), "must respect retry_at")
        assertNotNull(store.claimNext(nowMs = 9_000, leaseMs = 1_000))
    }

    @Test
    fun `failure without retry is terminal`() = runTest {
        val store = InMemoryJobStore()
        val id = store.enqueue(job())
        store.claimNext(2_000, 60_000)
        store.fail(id, "PERMANENT", retryAtMs = null, nowMs = 2_100)
        assertEquals(JobState.FAILED, store.all().single().state)
    }

    @Test
    fun `reconcile marks dead running jobs as interrupted`() = runTest {
        val store = InMemoryJobStore()
        store.enqueue(job())
        store.claimNext(nowMs = 1_000, leaseMs = 60_000)
        val reconciled = store.reconcileInterrupted(processStartMs = 5_000)
        assertEquals(1, reconciled)
        assertEquals(JobState.INTERRUPTED, store.all().single().state)
    }

    @Test
    fun `completed job is not claimed again`() = runTest {
        val store = InMemoryJobStore()
        val id = store.enqueue(job())
        store.claimNext(2_000, 60_000)
        store.complete(id, 2_500)
        assertNull(store.claimNext(3_000, 60_000))
        assertTrue(store.all().single().finishedAtMs == 2_500L)
    }
}

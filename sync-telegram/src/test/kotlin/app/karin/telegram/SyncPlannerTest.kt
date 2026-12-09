package app.karin.telegram

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncPlannerTest {

    private val planner = SyncPlanner()

    private fun chat(
        id: String,
        lastAt: Long = 1_000,
        recentDone: Boolean = false,
        backfilled: Boolean = false,
        errors: Int = 0,
        floodUntil: Long? = null,
        oldest: Long? = null,
    ) = ChatSyncState(
        chatId = id, kind = ChatKind.PRIVATE, lastMessageAtMs = lastAt,
        recentSliceDone = recentDone, fullyBackfilled = backfilled,
        consecutiveErrors = errors, floodWaitUntilMs = floodUntil, oldestLoadedMsgId = oldest,
    )

    @Test
    fun `recent slice goes to the most active chat first`() {
        val action = planner.next(
            listOf(chat("old", lastAt = 100), chat("active", lastAt = 9_000)),
            nowMs = 10_000,
        )
        assertEquals("active", (action as SyncAction.FetchRecent).chatId)
    }

    @Test
    fun `deep backfill only starts after the recent slice is done`() {
        val action = planner.next(listOf(chat("a", recentDone = false, oldest = 500)), nowMs = 10_000)
        assertTrue(action is SyncAction.FetchRecent)

        val deep = planner.next(listOf(chat("a", recentDone = true, oldest = 500)), nowMs = 10_000)
        assertEquals(500L, (deep as SyncAction.FetchOlder).fromMessageId)
    }

    @Test
    fun `flood wait blocks the account-wide planner`() {
        val action = planner.next(listOf(chat("a", floodUntil = 60_000)), nowMs = 10_000)
        assertTrue(action is SyncAction.Wait)
        assertEquals(60_000L, (action as SyncAction.Wait).untilMs)
    }

    @Test
    fun `a chat with too many errors is skipped, others continue`() {
        val action = planner.next(
            listOf(chat("broken", errors = 3), chat("fine", lastAt = 5_000)),
            nowMs = 10_000,
        )
        assertEquals("fine", (action as SyncAction.FetchRecent).chatId)
    }

    @Test
    fun `everything done means idle`() {
        val action = planner.next(listOf(chat("a", recentDone = true, backfilled = true)), nowMs = 10_000)
        assertEquals(SyncAction.Idle, action)
    }

    @Test
    fun `backoff grows and is capped`() {
        assertEquals(0, planner.backoffMs(0))
        val b1 = planner.backoffMs(1)
        val b3 = planner.backoffMs(3)
        assertTrue(b3 > b1)
        assertTrue(planner.backoffMs(30) <= 18 * 60_000L)
    }

    @Test
    fun `empty account is idle, not a crash`() {
        assertEquals(SyncAction.Idle, planner.next(emptyList(), nowMs = 0))
    }
}

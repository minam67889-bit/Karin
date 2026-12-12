package app.karin.telegram

/**
 * Sync policy (docs/TELEGRAM_INTEGRATION.md §4). Deliberately a pure function of state so it can
 * be unit-tested without TDLib, a network, or an account.
 *
 * Ordering rule: a "recent slice" of every active chat is fetched first (so search and memory
 * become useful in minutes), then the deep backfill runs chat by chat. This inversion is the
 * difference between a usable product and three days of indexing.
 */
public enum class ChatKind { PRIVATE, GROUP, SUPERGROUP, CHANNEL, SAVED }

public data class ChatSyncState(
    val chatId: String,
    val kind: ChatKind,
    val lastMessageAtMs: Long,
    val newestLoadedMsgId: Long? = null,
    val oldestLoadedMsgId: Long? = null,
    val recentSliceDone: Boolean = false,
    val fullyBackfilled: Boolean = false,
    val consecutiveErrors: Int = 0,
    val floodWaitUntilMs: Long? = null,
)

public sealed class SyncAction {
    public data class FetchRecent(val chatId: String, val limit: Int) : SyncAction()
    public data class FetchOlder(val chatId: String, val fromMessageId: Long, val limit: Int) : SyncAction()
    public data object Idle : SyncAction()
    public data class Wait(val untilMs: Long, val reason: String) : SyncAction()
}

public class SyncPlanner(
    // TDLib rejects getChatHistory limits above 100; keep the planner within the wire contract.
    private val recentSliceSize: Int = 100,
    private val pageSize: Int = 100,
    private val maxConsecutiveErrors: Int = 3,
) {

    public fun next(chats: List<ChatSyncState>, nowMs: Long): SyncAction {
        if (chats.isEmpty()) return SyncAction.Idle

        // 1. Respect server-imposed waits before doing anything else.
        val flooded = chats.filter { (it.floodWaitUntilMs ?: 0) > nowMs }
        if (flooded.size == chats.size) {
            return SyncAction.Wait(flooded.minOf { it.floodWaitUntilMs!! }, "FLOOD_WAIT")
        }

        val usable = chats.filter { (it.floodWaitUntilMs ?: 0) <= nowMs && it.consecutiveErrors < maxConsecutiveErrors }

        // 2. Recent slice first, newest activity first.
        val needsRecent = usable.filter { !it.recentSliceDone }.maxByOrNull { it.lastMessageAtMs }
        if (needsRecent != null) return SyncAction.FetchRecent(needsRecent.chatId, recentSliceSize)

        // 3. Then deep backfill; most recently active chat first.
        val needsDeep = usable.filter { !it.fullyBackfilled && it.recentSliceDone }.maxByOrNull { it.lastMessageAtMs }
        if (needsDeep != null) {
            val from = needsDeep.oldestLoadedMsgId
                ?: return SyncAction.FetchRecent(needsDeep.chatId, pageSize)
            return SyncAction.FetchOlder(needsDeep.chatId, from, pageSize)
        }

        val allBlocked = usable.isEmpty() && flooded.isNotEmpty()
        if (allBlocked) return SyncAction.Wait(flooded.minOf { it.floodWaitUntilMs!! }, "FLOOD_WAIT")

        return SyncAction.Idle
    }

    /** Exponential backoff with bounded jitter, capped — never a retry storm (TELEGRAM_INTEGRATION §8). */
    public fun backoffMs(
        consecutiveErrors: Int,
        jitterFraction: Double = 0.2,
        randomUnit: Double = kotlin.random.Random.nextDouble(),
    ): Long {
        if (consecutiveErrors <= 0) return 0
        val base = 1_000L shl (consecutiveErrors - 1).coerceAtMost(10)
        val capped = base.coerceAtMost(15 * 60_000L)
        val spread = jitterFraction.coerceIn(0.0, 0.5) * (randomUnit.coerceIn(0.0, 1.0) * 2.0 - 1.0)
        return (capped * (1.0 + spread)).toLong().coerceAtLeast(500L)
    }

    public fun shouldDisable(chat: ChatSyncState): Boolean = chat.consecutiveErrors >= maxConsecutiveErrors
}

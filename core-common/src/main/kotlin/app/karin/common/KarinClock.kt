package app.karin.common

import java.time.Instant

/** Injected clock — tests need to travel in time for retention/doze logic (`TEST_STRATEGY.md` §2). */
public interface KarinClock {
    public fun now(): Instant
    public fun nowMillis(): Long = now().toEpochMilli()
}

public object SystemKarinClock : KarinClock {
    override fun now(): Instant = Instant.now()
}

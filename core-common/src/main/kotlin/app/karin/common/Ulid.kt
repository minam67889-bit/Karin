package app.karin.common

import kotlin.random.Random

/**
 * ULID — 26 Crockford-base32 chars: 48-bit millisecond timestamp + 80-bit randomness.
 * Lexicographically sortable, offline-generatable, non-sequential (ADR-0016).
 */
public object Ulid {
    private const val ENCODING: String = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val TIME_LEN: Int = 10
    private const val TOTAL_LEN: Int = 26

    public fun random(random: Random = Random.Default): String =
        from(System.currentTimeMillis(), random.nextBytes(10))

    public fun at(timestampMs: Long, random: Random = Random.Default): String =
        from(timestampMs, random.nextBytes(10))

    public fun from(timestampMs: Long, randomness: ByteArray): String {
        require(randomness.size >= 10) { "ULID randomness needs >= 10 bytes, got ${randomness.size}" }
        require(timestampMs >= 0) { "timestamp must be non-negative" }

        val chars = CharArray(TOTAL_LEN)
        var ts = timestampMs
        for (i in TIME_LEN - 1 downTo 0) {
            chars[i] = ENCODING[(ts and 0x1F).toInt()]
            ts = ts shr 5
        }

        // 80-bit randomness split as hi = 16 bits, lo = 64 bits.
        var hi = 0L
        var lo = 0L
        for (i in 0 until 8) {
            lo = (lo shl 8) or (randomness[i].toLong() and 0xFF)
        }
        hi = ((randomness[8].toLong() and 0xFF) shl 8) or (randomness[9].toLong() and 0xFF)

        for (j in 0 until 16) {
            val shift = 75 - 5 * j
            val value: Long = when {
                shift + 4 < 64 -> (lo ushr shift) and 0x1F
                shift >= 64 -> (hi ushr (shift - 64)) and 0x1F
                else -> ((lo ushr shift) or (hi shl (64 - shift))) and 0x1F
            }
            chars[TIME_LEN + j] = ENCODING[value.toInt()]
        }
        return String(chars)
    }

    /** Structural validation only — ULIDs are not secrets and carry no check digit. */
    public fun isValid(candidate: String): Boolean {
        if (candidate.length != TOTAL_LEN) return false
        if (candidate.any { ENCODING.indexOf(it) < 0 }) return false
        // first char encodes only 2 meaningful bits (max value 7)
        return ENCODING.indexOf(candidate[0]) <= 7
    }

    /** Milliseconds encoded in the ULID; -1 when the input is malformed. */
    public fun timestampOf(ulid: String): Long {
        if (!isValid(ulid)) return -1
        var ts = 0L
        for (i in 0 until TIME_LEN) {
            ts = (ts shl 5) or ENCODING.indexOf(ulid[i]).toLong()
        }
        return ts
    }
}

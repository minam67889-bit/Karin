package app.karin.common

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UlidTest {
    private val fixed = ByteArray(10) { it.toByte() }

    @Test
    fun `encodes the documented length and alphabet`() {
        val u = Ulid.from(1_700_000_000_000, fixed)
        assertEquals(26, u.length)
        assertTrue(Ulid.isValid(u), "generated ULID failed validation: $u")
    }

    @Test
    fun `timestamp round-trips`() {
        val ts = 1_700_000_123_456
        assertEquals(ts, Ulid.timestampOf(Ulid.from(ts, fixed)))
    }

    @Test
    fun `lexicographic order follows time`() {
        val a = Ulid.from(1_000, fixed)
        val b = Ulid.from(2_000, fixed)
        assertTrue(a < b, "expected $a < $b")
    }

    @Test
    fun `randomness changes value but not time prefix`() {
        val a = Ulid.at(1_600_000_000_000, Random(1))
        val b = Ulid.at(1_600_000_000_000, Random(2))
        assertEquals(a.substring(0, 10), b.substring(0, 10))
        assertTrue(a != b)
    }

    @Test
    fun `rejects malformed input`() {
        assertFalse(Ulid.isValid(""))
        assertFalse(Ulid.isValid("I".repeat(26)))                  // I is not Crockford base32
        assertFalse(Ulid.isValid("01ARZ3NDEKTSV4RRFFQ69G5FA"))     // 25 chars
        assertFalse(Ulid.isValid("Z".repeat(26)))                  // first char must encode <= 7
        assertEquals(-1L, Ulid.timestampOf("nope"))
    }
}

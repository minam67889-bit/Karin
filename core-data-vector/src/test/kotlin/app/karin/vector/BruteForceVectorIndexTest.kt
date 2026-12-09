package app.karin.vector

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BruteForceVectorIndexTest {

    private fun v(vararg xs: Float) = xs

    @Test
    fun `nearest neighbour is returned first`() = runTest {
        val index = BruteForceVectorIndex(3, "test-embed")
        index.upsert(listOf("a" to v(1f, 0f, 0f), "b" to v(0f, 1f, 0f), "c" to v(0.9f, 0.1f, 0f)))
        val hits = index.search(v(1f, 0f, 0f), k = 2)
        assertEquals(listOf("a", "c"), hits.map { it.id })
        assertEquals(2, hits.size)
    }

    @Test
    fun `deleting removes a vector`() = runTest {
        val index = BruteForceVectorIndex(2, "m")
        index.upsert(listOf("a" to v(1f, 0f)))
        index.delete(listOf("a"))
        assertTrue(index.search(v(1f, 0f), 1).isEmpty())
        assertEquals(0, index.stats().count)
    }

    @Test
    fun `dimension mismatch is an error, never a silent truncation`() = runTest {
        val index = BruteForceVectorIndex(3, "m")
        assertFailsWith<IllegalArgumentException> { index.upsert(listOf("a" to v(1f, 2f))) }
        assertFailsWith<IllegalArgumentException> { index.search(v(1f), 1) }
    }

    @Test
    fun `model change marks the index stale and empties it`() = runTest {
        val index = BruteForceVectorIndex(2, "old")
        index.upsert(listOf("a" to v(1f, 0f)))
        index.markStale(4, "new")
        assertEquals("new", index.stats().modelId)
        assertEquals(0, index.stats().count)
    }

    @Test
    fun `normalisation makes cosine equal to dot`() {
        val n = BruteForceVectorIndex.normalise(floatArrayOf(3f, 4f))
        assertEquals(0.6f, n[0], 0.0001f)
        assertEquals(0.8f, n[1], 0.0001f)
    }
}

package app.karin.search

import app.karin.domain.port.ScoredId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HybridSearchTest {

    @Test
    fun `rrf prefers documents found by both arms`() {
        val semantic = listOf(ScoredId("a", 0.9), ScoredId("b", 0.8), ScoredId("c", 0.7))
        val keyword = listOf(ScoredId("c", 12.0), ScoredId("d", 9.0))
        val fused = Rrf.fuse(listOf(semantic, keyword))
        assertEquals("c", fused.first().id)
    }

    @Test
    fun `rrf is stable under score scale changes`() {
        val a = Rrf.fuse(listOf(listOf(ScoredId("x", 1.0), ScoredId("y", 0.5)), listOf(ScoredId("y", 0.4))))
        val b = Rrf.fuse(listOf(listOf(ScoredId("x", 1000.0), ScoredId("y", 1.0)), listOf(ScoredId("y", 999.0))))
        assertEquals(a.map { it.id }, b.map { it.id })
    }

    @Test
    fun `empty arms produce empty result`() {
        assertTrue(Rrf.fuse(listOf(emptyList(), emptyList())).isEmpty())
    }

    @Test
    fun `blend applies recency and respects limit`() {
        val out = Rrf.blend(
            semantic = listOf(ScoredId("old", 0.9)),
            keyword = emptyList(),
            recencyBoost = { if (it == "old") 0.0 else 1.0 },
            limit = 1,
        )
        assertEquals(1, out.size)
    }

    @Test
    fun `fts expression normalises, prefix-expands and caps terms`() {
        val expr = FtsQueryBuilder.toMatchExpression("قرارداد اسفند قرارداد")
        assertEquals("\"قرارداد\"* AND \"اسفند\"*", expr)
    }

    @Test
    fun `fts expression rejects unusable input`() {
        assertNull(FtsQueryBuilder.toMatchExpression("   "))
        assertNull(FtsQueryBuilder.toMatchExpression("a b"))
    }

    @Test
    fun `fts expression cannot be used to inject operators`() {
        val expr = FtsQueryBuilder.toMatchExpression("x\" OR \"y")
        assertTrue(expr == null || !expr.contains(" OR "), "operator survived: $expr")
    }

    @Test
    fun `like escaping neutralises wildcards`() {
        assertEquals("50\\% off", FtsQueryBuilder.escapeLike("50% off"))
    }

    @Test
    fun `a mixed persian-english query yields one AND expression with folded terms`() {
        assertEquals("\"nda\"* AND \"قرارداد\"*", FtsQueryBuilder.toMatchExpression("NDA، قرارداد"))
        assertEquals("\"acme\"*", FtsQueryBuilder.toMatchExpression("Acme!"))
    }

    @Test
    fun `punctuation-only queries produce no MATCH expression`() {
        assertNull(FtsQueryBuilder.toMatchExpression("!!! ?? --"))
    }
}

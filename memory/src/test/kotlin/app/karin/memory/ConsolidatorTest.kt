package app.karin.memory

import app.karin.domain.model.MemoryItem
import app.karin.domain.model.MemoryKind
import app.karin.domain.model.OccurredPrecision
import app.karin.domain.model.Provenance
import app.karin.domain.model.SourceRef
import app.karin.domain.model.TrustClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConsolidatorTest {

    private val consolidator = Consolidator(similarity = { a, b -> if (a == b) 1.0 else 0.0 })

    private fun item(
        id: String,
        claim: String,
        trust: TrustClass = TrustClass.INFERRED,
        confidence: Double = 0.7,
        occurredAt: Long? = null,
        subject: String? = "ali",
    ) = MemoryItem(
        id = id,
        kind = MemoryKind.DECISION,
        claim = claim,
        trustClass = trust,
        confidence = confidence,
        subjectPersonId = subject,
        occurredAt = occurredAt,
        occurredPrecision = if (occurredAt != null) OccurredPrecision.DAY else OccurredPrecision.UNKNOWN,
        extractorModelId = if (trust == TrustClass.INFERRED) "qwen3-4b" else null,
        extractorVersion = "extract-v1",
        userConfirmed = trust == TrustClass.USER_ASSERTED,
        provenance = listOf(Provenance(SourceRef.Message("m1"), quote = "q")),
        createdAt = 0, updatedAt = 0,
    )

    @Test
    fun `identical claim merges instead of duplicating`() {
        val existing = item("a", "Signing postponed to March")
        val candidate = item("b", "Signing postponed to March")
        assertTrue(consolidator.decide(candidate, listOf(existing)) is Consolidator.Decision.Merge)
    }

    @Test
    fun `much better candidate supersedes`() {
        val existing = item("a", "Signing postponed to March", confidence = 0.55)
        val candidate = item("b", "Signing postponed to March", confidence = 0.85)
        assertTrue(consolidator.decide(candidate, listOf(existing)) is Consolidator.Decision.Supersede)
    }

    @Test
    fun `user assertion is never overwritten by inference`() {
        val userItem = item("u", "Signing is in March", trust = TrustClass.USER_ASSERTED, confidence = 0.99)
        val inference = item("i", "Signing is in March", confidence = 0.9)
        val decision = consolidator.decide(inference, listOf(userItem))
        assertTrue(decision is Consolidator.Decision.Duplicate, "expected duplicate, got $decision")
    }

    @Test
    fun `contradicting observations become a conflict, not a silent overwrite`() {
        val existing = item("a", "Meeting is on Monday", confidence = 0.8)
        val candidate = item("b", "Meeting is cancelled", confidence = 0.8)
        val decision = consolidator.decide(candidate, listOf(existing))
        assertTrue(decision is Consolidator.Decision.Conflict, "expected conflict, got $decision")
    }

    @Test
    fun `different dates in the same slot are a conflict`() {
        val existing = item("a", "Contract signed", occurredAt = 1_700_000_000_000)
        val candidate = item("b", "Contract signed", occurredAt = 1_710_000_000_000)
        val decision = consolidator.decide(candidate, listOf(existing))
        assertTrue(decision is Consolidator.Decision.Conflict, "expected conflict, got $decision")
    }

    @Test
    fun `unrelated claim is simply added`() {
        val existing = item("a", "Signing postponed to March")
        val candidate = item("b", "Ali prefers voice calls", subject = "ali")
        assertEquals(Consolidator.Decision.Add, consolidator.decide(candidate, listOf(existing)))
    }
}

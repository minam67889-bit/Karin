package app.karin.domain

import app.karin.domain.model.ConfidenceBand
import app.karin.domain.model.MemoryItem
import app.karin.domain.model.MemoryKind
import app.karin.domain.model.Provenance
import app.karin.domain.model.SourceRef
import app.karin.domain.model.TrustClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MemoryItemTest {

    private fun item(
        trust: TrustClass = TrustClass.OBSERVED,
        confidence: Double = 0.9,
        modelId: String? = null,
        confirmed: Boolean = false,
        provenance: List<Provenance> = listOf(
            Provenance(SourceRef.Message("m1"), quote = "let's push the signing to March"),
        ),
    ) = MemoryItem(
        id = "mem1",
        kind = MemoryKind.DECISION,
        claim = "Signing postponed to March",
        trustClass = trust,
        confidence = confidence,
        extractorModelId = modelId,
        extractorVersion = "extract-v1",
        userConfirmed = confirmed,
        provenance = provenance,
        createdAt = 0,
        updatedAt = 0,
    )

    @Test
    fun `inferred requires a model id`() {
        assertFailsWith<IllegalArgumentException> { item(trust = TrustClass.INFERRED) }
        item(trust = TrustClass.INFERRED, modelId = "qwen3-4b")
    }

    @Test
    fun `derived memory requires provenance`() {
        assertFailsWith<IllegalArgumentException> { item(provenance = emptyList()) }
    }

    @Test
    fun `confidence is bounded`() {
        assertFailsWith<IllegalArgumentException> { item(confidence = 1.5) }
    }

    @Test
    fun `inferred memory without confirmation is never asserted`() {
        val m = item(trust = TrustClass.INFERRED, modelId = "qwen3-4b", confidence = 0.95)
        assertEquals(ConfidenceBand.LIKELY, m.displayBand())

        val confirmed = item(trust = TrustClass.INFERRED, modelId = "qwen3-4b", confidence = 0.95, confirmed = true)
        assertEquals(ConfidenceBand.ASSERTED, confirmed.displayBand())
    }

    @Test
    fun `content hash is stable and edit-sensitive`() {
        val a = app.karin.domain.model.RawMessage("i", "c", 1, null, 0, null, "", null)
        val h1 = app.karin.domain.model.RawMessage.contentHash("c", 1, "hello", null)
        val h2 = app.karin.domain.model.RawMessage.contentHash("c", 1, "hello", null)
        val h3 = app.karin.domain.model.RawMessage.contentHash("c", 1, "hello!", null)
        val h4 = app.karin.domain.model.RawMessage.contentHash("c", 1, "hello", 99L)
        assertEquals(h1, h2)
        assertEquals(false, h1 == h3)
        assertEquals(false, h1 == h4)
        assertEquals(64, h1.length)
        requireNotNull(a.id)
    }
}

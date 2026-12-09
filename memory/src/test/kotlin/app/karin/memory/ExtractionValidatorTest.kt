package app.karin.memory

import app.karin.common.UntrustedText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExtractionValidatorTest {

    private val validator = ExtractionValidator()

    private val sources = mapOf(
        "message:m1" to UntrustedText.fromIngestionEdge("let's push the signing to March"),
        "message:m2" to UntrustedText.fromIngestionEdge("من قرارداد را تا اسفند تمدید کردم"),
    )

    private fun batch(vararg items: ExtractedItem) = ExtractionBatch(items = items.toList())

    @Test
    fun `accepts an item whose quote exists in the source`() {
        val out = validator.validate(
            batch(
                ExtractedItem(
                    kind = "DECISION",
                    claim = "Signing postponed to March",
                    confidence = 0.8,
                    evidence = listOf(Evidence("message:m1", "push the signing to March")),
                ),
            ),
            sources, modelId = "qwen3-4b", nowMs = 1_700_000_000_000,
        ).single()

        assertTrue(out is ExtractionValidator.Outcome.Accepted, "expected accepted, got $out")
        val item = (out as ExtractionValidator.Outcome.Accepted).item
        assertEquals("qwen3-4b", item.extractorModelId)
        assertTrue(item.confidence in 0.5..0.95)
        assertEquals(1, item.provenance.size)
    }

    @Test
    fun `rejects a hallucinated quote`() {
        val out = validator.validate(
            batch(
                ExtractedItem(
                    kind = "FACT",
                    claim = "Ali agreed to pay 5000 euros",
                    evidence = listOf(Evidence("message:m1", "Ali agreed to pay 5000 euros")),
                ),
            ),
            sources, modelId = "qwen3-4b", nowMs = 1L,
        ).single()

        assertTrue(out is ExtractionValidator.Outcome.Rejected)
        assertEquals(
            ExtractionValidator.RejectReason.QUOTE_NOT_FOUND,
            (out as ExtractionValidator.Outcome.Rejected).reason,
        )
    }

    @Test
    fun `rejects an item citing a source that does not exist`() {
        val out = validator.validate(
            batch(ExtractedItem(kind = "FACT", claim = "x", evidence = listOf(Evidence("message:ghost", "x")))),
            sources, modelId = "m", nowMs = 1L,
        ).single()
        assertTrue(out is ExtractionValidator.Outcome.Rejected)
    }

    @Test
    fun `rejects unknown kind and empty evidence`() {
        val unknown = validator.validate(
            batch(ExtractedItem(kind = "SECRET_COMMAND", claim = "do it", evidence = listOf(Evidence("message:m1", "signing")))),
            sources, modelId = "m", nowMs = 1L,
        ).single()
        assertEquals(ExtractionValidator.RejectReason.UNKNOWN_KIND, (unknown as ExtractionValidator.Outcome.Rejected).reason)

        val noEvidence = validator.validate(
            batch(ExtractedItem(kind = "FACT", claim = "do it")),
            sources, modelId = "m", nowMs = 1L,
        ).single()
        assertEquals(ExtractionValidator.RejectReason.NO_EVIDENCE, (noEvidence as ExtractionValidator.Outcome.Rejected).reason)
    }

    @Test
    fun `confidence never exceeds 095 without user confirmation`() {
        val out = validator.validate(
            batch(
                ExtractedItem(
                    kind = "PROMISE", claim = "push the signing to March",
                    confidence = 1.0,
                    evidence = listOf(Evidence("message:m1", "let's push the signing to March")),
                ),
            ),
            sources, modelId = "m", nowMs = 1L,
        ).single() as ExtractionValidator.Outcome.Accepted
        assertTrue(out.item.confidence <= 0.95)
    }

    @Test
    fun `persian quotes match after normalisation`() {
        val score = validator.quoteScore(sources.getValue("message:m2").forDisplay(), "قرارداد را تا اسفند تمدید")
        assertTrue(score > 0.0, "persian quote should match, score=$score")
    }

    @Test
    fun `relative dates are not invented`() {
        assertEquals(null, validator.parseDate("next Friday"))
        assertEquals(1_700_006_400_000L, validator.parseDate("2023-11-15"))
        assertEquals(123L, validator.parseDate("123"))
    }
}

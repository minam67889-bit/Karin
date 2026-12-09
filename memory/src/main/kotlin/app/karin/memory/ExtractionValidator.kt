package app.karin.memory

import app.karin.common.FarsiNormalizer
import app.karin.common.UntrustedText
import app.karin.common.Ulid
import app.karin.domain.model.MemoryItem
import app.karin.domain.model.MemoryKind
import app.karin.domain.model.OccurredPrecision
import app.karin.domain.model.Provenance
import app.karin.domain.model.SourceRef
import app.karin.domain.model.TrustClass

/**
 * The gate between "the model said something" and "the user's memory now contains it"
 * (docs/MEMORY_ENGINE.md §3.2–3.4). Nothing here trusts the model: every item must be
 * grounded in a verbatim quote from a real source, and the confidence is recomputed.
 */
public class ExtractionValidator(
    private val extractorVersion: String = "extract-v1",
) {

    public sealed class Outcome {
        public data class Accepted(val item: MemoryItem, val commitment: CommitmentDraft?) : Outcome()
        public data class Rejected(val reason: RejectReason, val detail: String) : Outcome()
    }

    public enum class RejectReason {
        NO_EVIDENCE, QUOTE_NOT_FOUND, UNKNOWN_KIND, EMPTY_CLAIM, EMPTY_SOURCE, SIZE_LIMIT,
    }

    public data class CommitmentDraft(
        val direction: String,
        val dueAtMs: Long?,
        val status: String,
    )

    /** Maximum characters accepted from one model response; guards against runaway output. */
    private val maxClaimChars = 600
    private val maxQuoteChars = 1_200

    /**
     * @param sources map of source id (e.g. "message:01J...") → its untrusted text, as stitched at ingest
     */
    public fun validate(
        batch: ExtractionBatch,
        sources: Map<String, UntrustedText>,
        modelId: String,
        nowMs: Long,
    ): List<Outcome> = batch.items.map { validateOne(it, sources, modelId, nowMs) }

    private fun validateOne(
        raw: ExtractedItem,
        sources: Map<String, UntrustedText>,
        modelId: String,
        nowMs: Long,
    ): Outcome {
        if (raw.claim.isBlank()) return Outcome.Rejected(RejectReason.EMPTY_CLAIM, "blank claim")
        if (raw.claim.length > maxClaimChars) return Outcome.Rejected(RejectReason.SIZE_LIMIT, "claim too long")

        val kind = kindOf(raw.kind) ?: return Outcome.Rejected(RejectReason.UNKNOWN_KIND, raw.kind)

        val accepted = mutableListOf<Provenance>()
        var strongest = 0.0
        for (ev in raw.evidence) {
            if (ev.quote.length > maxQuoteChars) continue
            val source = sources[ev.source] ?: continue
            val match = quoteScore(source.forDisplay(), ev.quote)
            if (match > 0.0) {
                accepted += Provenance(
                    source = parseSourceRef(ev.source),
                    quote = ev.quote,
                    weight = match,
                )
                if (match > strongest) strongest = match
            }
        }

        if (raw.evidence.isEmpty()) return Outcome.Rejected(RejectReason.NO_EVIDENCE, "no evidence array")
        if (accepted.isEmpty()) return Outcome.Rejected(RejectReason.QUOTE_NOT_FOUND, "no quote found in any cited source")

        val sourceTrust = sources.keys.firstOrNull()?.let { 0.7 } ?: 0.7
        val modelConfidence = raw.confidence.coerceIn(0.0, 1.0)
        val confidence = (0.15 + 0.45 * strongest + 0.25 * modelConfidence + 0.15 * sourceTrust).coerceIn(0.0, 0.95)

        val item = MemoryItem(
            id = Ulid.at(nowMs),
            kind = kind,
            claim = sanitiseClaim(raw.claim),
            trustClass = TrustClass.INFERRED,
            confidence = confidence,
            subjectPersonId = resolveSubject(raw.subject),
            occurredAt = parseDate(raw.occurredAt),
            occurredPrecision = precisionOf(raw.occurredPrecision),
            extractorModelId = modelId,
            extractorVersion = extractorVersion,
            userConfirmed = false,
            provenance = accepted,
            createdAt = nowMs,
            updatedAt = nowMs,
        )

        val commitment = raw.commitment?.let {
            CommitmentDraft(
                direction = it.direction ?: "MUTUAL",
                dueAtMs = parseDate(it.dueAt),
                status = it.status ?: "OPEN",
            )
        }
        return Outcome.Accepted(item, commitment)
    }

    /**
     * 1.0 for a verbatim (normalised) match, 0.6 for a whitespace/punctuation-tolerant match,
     * 0.0 when the quote is not in the source at all — which is the case we most care about,
     * because it is what a hallucinated citation looks like.
     */
    internal fun quoteScore(sourceText: String, quote: String): Double {
        if (quote.isBlank()) return 0.0
        val s = FarsiNormalizer.normalize(sourceText)
        val q = FarsiNormalizer.normalize(quote)
        if (q.isEmpty()) return 0.0
        if (s.contains(q)) return 1.0
        val squashedS = s.filterNot { it.isWhitespace() || it in PUNCT }
        val squashedQ = q.filterNot { it.isWhitespace() || it in PUNCT }
        return if (squashedQ.isNotEmpty() && squashedS.contains(squashedQ)) 0.6 else 0.0
    }

    private fun kindOf(raw: String): MemoryKind? = when (raw.trim().uppercase()) {
        "FACT" -> MemoryKind.FACT
        "PREFERENCE" -> MemoryKind.PREFERENCE
        "EVENT" -> MemoryKind.EVENT
        "DECISION" -> MemoryKind.DECISION
        "PROMISE" -> MemoryKind.PROMISE
        "RELATIONSHIP_NOTE" -> MemoryKind.RELATIONSHIP_NOTE
        "PERSON_NOTE" -> MemoryKind.PERSON_NOTE
        "TOPIC" -> MemoryKind.TOPIC
        else -> null
    }

    /** "person:ali" or "person:self" → the suffix; unresolvable subjects become null, never guessed. */
    private fun resolveSubject(subject: String?): String? =
        subject?.takeIf { it.startsWith("person:") }?.removePrefix("person:")?.takeIf { it.isNotBlank() }

    /** Only ISO-8601 dates (YYYY-MM-DD) or epoch millis are accepted. No relative-time guessing. */
    internal fun parseDate(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return it }
        return runCatching {
            java.time.LocalDate.parse(raw).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrNull()
    }

    private fun precisionOf(raw: String?): OccurredPrecision = when (raw?.uppercase()) {
        "EXACT" -> OccurredPrecision.EXACT
        "DAY" -> OccurredPrecision.DAY
        "WEEK" -> OccurredPrecision.WEEK
        "MONTH" -> OccurredPrecision.MONTH
        else -> OccurredPrecision.UNKNOWN
    }

    /** Strips control characters and clamps length; the text is data, never markup. */
    private fun sanitiseClaim(claim: String): String =
        claim.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
            .trim()
            .take(maxClaimChars)

    private fun parseSourceRef(id: String): SourceRef = when {
        id.startsWith("message:") -> SourceRef.Message(id.removePrefix("message:"))
        id.startsWith("segment:") -> SourceRef.TranscriptSegment(id.removePrefix("segment:"))
        id.startsWith("note:") -> SourceRef.ManualNote(id.removePrefix("note:"))
        id.startsWith("memory:") -> SourceRef.Memory(id.removePrefix("memory:"))
        else -> SourceRef.Message(id)
    }

    private companion object {
        val PUNCT = charArrayOf('.', ',', '،', '؛', ';', ':', '!', '?', '؟', '"', '\'', '«', '»', '(', ')', '…')
    }
}

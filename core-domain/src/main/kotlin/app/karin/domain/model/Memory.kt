package app.karin.domain.model

import app.karin.common.UntrustedText

/** How a claim came to be believed (ADR-0009). */
public enum class TrustClass {
    /** Directly quoted from a stored source. */
    OBSERVED,

    /** Typed or corrected by the user — highest authority. */
    USER_ASSERTED,

    /** Produced by the model; always carries an extractor id. */
    INFERRED,
}

public enum class MemoryKind { FACT, PREFERENCE, EVENT, DECISION, PROMISE, RELATIONSHIP_NOTE, PERSON_NOTE, TOPIC }

public enum class MemoryStatus { ACTIVE, SUPERSEDED, REJECTED, DELETED, NEEDS_REVIEW }

public enum class OccurredPrecision { EXACT, DAY, WEEK, MONTH, UNKNOWN }

/** Where a memory came from. At least one is required for every non-manual memory. */
public sealed class SourceRef {
    public abstract val id: String

    public data class Message(override val id: String) : SourceRef()
    public data class TranscriptSegment(override val id: String) : SourceRef()
    public data class ManualNote(override val id: String) : SourceRef()
    public data class Memory(override val id: String) : SourceRef()
}

/**
 * A single citation: which source, which verbatim span, and how strongly it supports the claim.
 * [quote] must be a substring of the cited source text — enforced by [app.karin.memory.ExtractionValidator].
 */
public data class Provenance(
    val source: SourceRef,
    val quote: String?,
    val spanStart: Int? = null,
    val spanEnd: Int? = null,
    val weight: Double = 1.0,
)

public data class MemoryItem(
    val id: String,
    val kind: MemoryKind,
    val claim: String,
    val status: MemoryStatus = MemoryStatus.ACTIVE,
    val trustClass: TrustClass,
    val confidence: Double,
    val subjectPersonId: String? = null,
    val occurredAt: Long? = null,
    val occurredPrecision: OccurredPrecision = OccurredPrecision.UNKNOWN,
    val extractorModelId: String? = null,
    val extractorVersion: String,
    val userConfirmed: Boolean = false,
    val supersededBy: String? = null,
    val provenance: List<Provenance>,
    val createdAt: Long,
    val updatedAt: Long,
) {
    init {
        require(confidence in 0.0..1.0) { "confidence must be in [0,1], was $confidence" }
        require(trustClass != TrustClass.INFERRED || extractorModelId != null) {
            "INFERRED memory must carry the model that produced it"
        }
        require(kind == MemoryKind.PERSON_NOTE || trustClass == TrustClass.USER_ASSERTED || provenance.isNotEmpty()) {
            "derived memory requires at least one provenance row"
        }
    }

    /** A model-produced item never reaches "high confidence" without a verbatim quote + user confirmation. */
    public fun displayBand(): ConfidenceBand = when {
        confidence >= 0.75 && (trustClass != TrustClass.INFERRED || userConfirmed) -> ConfidenceBand.ASSERTED
        confidence >= 0.50 -> ConfidenceBand.LIKELY
        else -> ConfidenceBand.UNVERIFIED
    }
}

public enum class ConfidenceBand { ASSERTED, LIKELY, UNVERIFIED }

public data class Commitment(
    val memoryId: String,
    val direction: Direction,
    val counterpartyPersonId: String?,
    val dueAt: Long?,
    val duePrecision: OccurredPrecision,
    val status: Status,
) {
    public enum class Direction { I_PROMISED, THEY_PROMISED, MUTUAL }
    public enum class Status { OPEN, DONE, BROKEN, CANCELLED }
}

public data class Person(
    val id: String,
    val displayName: String,
    val isSelf: Boolean = false,
    val mergedInto: String? = null,
)

public data class TimelineEntry(
    val id: String,
    val at: Long,
    val kind: Kind,
    val refId: String,
    val title: String,
    val salience: Double = 0.5,
) {
    public enum class Kind { MESSAGE, TRANSCRIPT, EVENT, DECISION, PROMISE, SUMMARY, NOTE }
}

/** A raw Telegram message as ingested — untrusted by construction. */
public data class RawMessage(
    val id: String,
    val chatId: String,
    val tgMessageId: Long,
    val senderPersonId: String?,
    val sentAt: Long,
    val editedAt: Long?,
    val contentHash: String,
    val text: UntrustedText?,
) {
    public companion object {
        /** Canonical hash for idempotent ingest (ADR-0016). */
        public fun contentHash(chatId: String, tgMessageId: Long, text: String?, editedAt: Long?): String {
            val payload = "$chatId|$tgMessageId|${text.orEmpty()}|${editedAt ?: 0}"
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { b -> "%02x".format(b) }
        }
    }
}

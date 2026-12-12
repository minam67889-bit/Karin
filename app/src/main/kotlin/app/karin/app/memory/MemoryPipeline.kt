package app.karin.app.memory

import app.karin.app.store.EncryptedJson
import app.karin.common.FarsiNormalizer
import app.karin.common.Ulid
import app.karin.domain.model.MemoryItem
import app.karin.domain.model.MemoryKind
import app.karin.domain.model.MemoryStatus
import app.karin.domain.model.OccurredPrecision
import app.karin.domain.model.Provenance
import app.karin.domain.model.SourceRef
import app.karin.domain.model.TrustClass
import app.karin.memory.Consolidator
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * Wires the previously unused `:memory` module ([Consolidator]) into the live Android session so
 * extracted and user-asserted memories are deduplicated, superseded safely, or surfaced as conflicts
 * instead of living only as flat unlinked [Card] rows.
 */
@Serializable
data class StoredMemory(
    val id: String,
    val kind: String,
    val claim: String,
    val status: String = MemoryStatus.ACTIVE.name,
    val trustClass: String = TrustClass.OBSERVED.name,
    val confidence: Double = 0.75,
    val subjectPersonId: String? = null,
    val occurredAt: Long? = null,
    val occurredPrecision: String = OccurredPrecision.UNKNOWN.name,
    val sourceKind: String = "manual",
    val sourceId: String = "",
    val quote: String? = null,
    val supersededBy: String? = null,
    val conflictWithId: String? = null,
    val conflictReason: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

class MemoryPipeline(private val store: EncryptedJson) {
    private val fileName = "memories_v2.json"
    private val serializer = ListSerializer(StoredMemory.serializer())
    private val consolidator = Consolidator(similarity = ::lexicalSimilarity)

    fun all(): List<StoredMemory> = store.read(fileName, serializer, emptyList())
        .sortedByDescending { it.updatedAt }

    fun active(): List<StoredMemory> = all().filter { it.status == MemoryStatus.ACTIVE.name }

    fun conflicts(): List<StoredMemory> = all().filter { it.status == MemoryStatus.NEEDS_REVIEW.name }

    fun ingest(candidate: StoredMemory): Consolidator.Decision {
        val current = all().toMutableList()
        val domainExisting = current.map { it.toDomain() }
        val decision = consolidator.decide(candidate.toDomain(), domainExisting)
        val now = System.currentTimeMillis()
        when (decision) {
            is Consolidator.Decision.Add -> current += candidate
            is Consolidator.Decision.Duplicate -> Unit
            is Consolidator.Decision.Merge -> {
                val idx = current.indexOfFirst { it.id == decision.existingId }
                if (idx >= 0) {
                    val prev = current[idx]
                    current[idx] = prev.copy(
                        confidence = maxOf(prev.confidence, candidate.confidence),
                        quote = prev.quote ?: candidate.quote,
                        updatedAt = now,
                    )
                }
            }
            is Consolidator.Decision.Supersede -> {
                val idx = current.indexOfFirst { it.id == decision.existingId }
                if (idx >= 0) {
                    current[idx] = current[idx].copy(
                        status = MemoryStatus.SUPERSEDED.name,
                        supersededBy = candidate.id,
                        updatedAt = now,
                    )
                }
                current += candidate
            }
            is Consolidator.Decision.Conflict -> {
                current += candidate.copy(
                    status = MemoryStatus.NEEDS_REVIEW.name,
                    conflictWithId = decision.existingId,
                    conflictReason = decision.reason,
                )
            }
        }
        store.write(fileName, serializer, current)
        return decision
    }

    fun resolveConflict(keepId: String, rejectId: String) {
        val now = System.currentTimeMillis()
        val updated = all().map { item ->
            when (item.id) {
                keepId -> item.copy(status = MemoryStatus.ACTIVE.name, conflictWithId = null, conflictReason = null, updatedAt = now)
                rejectId -> item.copy(status = MemoryStatus.REJECTED.name, supersededBy = keepId, updatedAt = now)
                else -> item
            }
        }
        store.write(fileName, serializer, updated)
    }

    private fun lexicalSimilarity(a: String, b: String): Double {
        val ta = FarsiNormalizer.normalize(a).split(' ').filter { it.length > 2 }.toSet()
        val tb = FarsiNormalizer.normalize(b).split(' ').filter { it.length > 2 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        return ta.intersect(tb).size.toDouble() / ta.union(tb).size.toDouble()
    }

    private fun StoredMemory.toDomain(): MemoryItem {
        val trust = runCatching { TrustClass.valueOf(trustClass) }.getOrDefault(TrustClass.OBSERVED)
        val ref = when (sourceKind) {
            "telegram" -> SourceRef.Message(sourceId.ifBlank { id })
            "speech" -> SourceRef.TranscriptSegment(sourceId.ifBlank { id })
            else -> SourceRef.ManualNote(sourceId.ifBlank { id })
        }
        return MemoryItem(
            id = id.ifBlank { Ulid.at(createdAt) },
            kind = runCatching { MemoryKind.valueOf(kind) }.getOrDefault(MemoryKind.FACT),
            claim = claim,
            status = runCatching { MemoryStatus.valueOf(status) }.getOrDefault(MemoryStatus.ACTIVE),
            trustClass = trust,
            confidence = confidence.coerceIn(0.0, 1.0),
            subjectPersonId = subjectPersonId,
            occurredAt = occurredAt,
            occurredPrecision = runCatching { OccurredPrecision.valueOf(occurredPrecision) }.getOrDefault(OccurredPrecision.UNKNOWN),
            extractorModelId = if (trust == TrustClass.INFERRED) "karin-extract-v2" else null,
            extractorVersion = "extract-v2",
            provenance = listOf(Provenance(source = ref, quote = quote)),
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }
}

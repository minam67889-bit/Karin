package app.karin.memory

import app.karin.common.FarsiNormalizer
import app.karin.domain.model.MemoryItem
import app.karin.domain.model.MemoryStatus
import app.karin.domain.model.TrustClass

/**
 * Decides what happens when a candidate memory meets the existing corpus
 * (docs/MEMORY_ENGINE.md §4). Deliberately conservative: contradictions are surfaced to the
 * user, never silently resolved in the model's favour, and a user assertion is never overwritten.
 */
public class Consolidator(
    private val similarity: (String, String) -> Double,
    private val mergeThreshold: Double = 0.86,
    private val tokenOverlapThreshold: Double = 0.7,
) {

    public sealed class Decision {
        public data object Add : Decision()

        /** Candidate is the same fact; attach provenance to [existingId]. */
        public data class Merge(val existingId: String) : Decision()

        /** Candidate replaces an older *inferred* item. */
        public data class Supersede(val existingId: String) : Decision()

        /** Sources disagree; keep both and ask the user. */
        public data class Conflict(val existingId: String, val reason: String) : Decision()

        /** Reject as an already-known duplicate with no new information. */
        public data class Duplicate(val existingId: String) : Decision()
    }

    public fun decide(candidate: MemoryItem, existing: List<MemoryItem>): Decision {
        if (candidate.trustClass == TrustClass.USER_ASSERTED) {
            val contradicted = existing.firstOrNull {
                it.status == MemoryStatus.ACTIVE && it.kind == candidate.kind &&
                    sameSlot(candidate, it) && !equivalent(candidate.claim, it.claim)
            }
            return if (contradicted != null) {
                Decision.Supersede(contradicted.id)
            } else {
                Decision.Add
            }
        }

        val sameSlot = existing.filter { it.status == MemoryStatus.ACTIVE && it.kind == candidate.kind && sameSlot(candidate, it) }

        val equivalent = sameSlot.filter { equivalent(candidate.claim, it.claim) }
        if (equivalent.isNotEmpty()) {
            val best = equivalent.maxBy { it.confidence }
            // Same wording, different time: the two sources disagree about *when*, which is a
            // contradiction the user must see, not a duplicate to merge (MEMORY_ENGINE §4.3).
            if (likelyContradiction(candidate, best)) {
                return Decision.Conflict(best.id, "same claim with different dates")
            }
            return when {
                best.trustClass == TrustClass.USER_ASSERTED -> Decision.Duplicate(best.id)
                candidate.confidence > best.confidence + 0.10 -> Decision.Supersede(best.id)
                else -> Decision.Merge(best.id)
            }
        }

        val rival = sameSlot.firstOrNull { likelyContradiction(candidate, it) }
        if (rival != null) {
            return when {
                rival.trustClass == TrustClass.USER_ASSERTED ->
                    Decision.Conflict(rival.id, "observation contradicts a user-asserted fact")
                rival.confidence >= 0.6 && candidate.confidence >= 0.6 ->
                    Decision.Conflict(rival.id, "two observations disagree")
                else -> Decision.Add
            }
        }
        return Decision.Add
    }

    /**
     * Same subject AND overlapping topic — never match two null subjects, and never treat two
     * unrelated facts about the same person ("Ali lives in Tehran" vs "Ali likes tea") as the same slot.
     */
    internal fun sameSlot(a: MemoryItem, b: MemoryItem): Boolean {
        val overlap = tokenOverlap(FarsiNormalizer.normalize(a.claim), FarsiNormalizer.normalize(b.claim))
        val samePerson = a.subjectPersonId != null && a.subjectPersonId == b.subjectPersonId
        return (samePerson && overlap >= 0.45) || overlap >= tokenOverlapThreshold
    }

    internal fun equivalent(x: String, y: String): Boolean =
        similarity(x, y) >= mergeThreshold || tokenOverlap(FarsiNormalizer.normalize(x), FarsiNormalizer.normalize(y)) >= 0.92

    /** Heuristic contradiction signal: same slot, high overlap, but different dates or negations. */
    internal fun likelyContradiction(candidate: MemoryItem, existing: MemoryItem): Boolean {
        if (candidate.occurredAt != null && existing.occurredAt != null &&
            candidate.occurredAt != existing.occurredAt &&
            candidate.occurredPrecision == existing.occurredPrecision
        ) return true

        // Match whole tokens only: substring matching made "no" match "know/now/November" and
        // Persian "نه" match "خانه" (house) and "برنامه" (plan).
        val cNorm = FarsiNormalizer.normalize(candidate.claim)
        val eNorm = FarsiNormalizer.normalize(existing.claim)
        val cNeg = NEGATION_TOKEN.containsMatchIn(cNorm)
        val eNeg = NEGATION_TOKEN.containsMatchIn(eNorm)
        return cNeg != eNeg && tokenOverlap(cNorm, eNorm) >= 0.5
    }

    internal fun tokenOverlap(a: String, b: String): Double {
        val ta = a.split(' ').filter { it.length > 2 }.toSet()
        val tb = b.split(' ').filter { it.length > 2 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.intersect(tb).size
        return inter.toDouble() / minOf(ta.size, tb.size)
    }

    private companion object {
        val NEGATION_TOKEN = Regex(
            """(?:^|[\s،,.;:!?])(?:not|no|never|cancel|cancelled|canceled|منتفی|لغو|نه|نیست|نشد|نمیشود|نمی‌شود)(?=$|[\s،,.;:!?])""",
            RegexOption.IGNORE_CASE,
        )
    }
}

package app.karin.search

import app.karin.common.FarsiNormalizer
import app.karin.domain.port.ScoredId

/**
 * Hybrid retrieval (docs/MEMORY_ENGINE.md §5.2): two independent arms, fused with Reciprocal
 * Rank Fusion. RRF is used because the arms' scores are not comparable (bm25 vs cosine);
 * normalising them would be a tuning trap that breaks whenever a model changes.
 */
public object Rrf {

    public const val DEFAULT_K: Int = 60

    public fun fuse(arms: List<List<ScoredId>>, k: Int = DEFAULT_K, limit: Int = 50): List<ScoredId> {
        val scores = LinkedHashMap<String, Double>()
        for (arm in arms) {
            arm.forEachIndexed { rank, hit ->
                scores[hit.id] = (scores[hit.id] ?: 0.0) + 1.0 / (k + rank + 1)
            }
        }
        return scores.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { ScoredId(it.key, it.value) }
    }

    /**
     * Weighted blend used when both arms are available and comparable by construction
     * (semantic + recency). Kept separate from [fuse] so the tests can pin both behaviours.
     */
    public fun blend(
        semantic: List<ScoredId>,
        keyword: List<ScoredId>,
        recencyBoost: (String) -> Double = { 0.0 },
        semanticWeight: Double = 0.55,
        keywordWeight: Double = 0.30,
        recencyWeight: Double = 0.15,
        limit: Int = 50,
    ): List<ScoredId> {
        val combined = mutableMapOf<String, Double>()
        semantic.forEach { combined[it.id] = (combined[it.id] ?: 0.0) + semanticWeight * it.score }
        keyword.forEach { combined[it.id] = (combined[it.id] ?: 0.0) + keywordWeight * it.score }
        for (id in combined.keys.toList()) {
            combined[id] = combined.getValue(id) + recencyWeight * recencyBoost(id)
        }
        return combined.entries.sortedByDescending { it.value }.take(limit).map { ScoredId(it.key, it.value) }
    }
}

/**
 * Builds the FTS5 MATCH expression. Input is normalised exactly like documents, and user text is
 * never concatenated into SQL: the caller binds [toMatchExpression]'s output as a single
 * parameter to `search_fts MATCH ?` (DATA_MODEL §5.1).
 */
public object FtsQueryBuilder {

    private const val MAX_TERMS = 12

    public fun toMatchExpression(rawQuery: String, prefixExpand: Boolean = true): String? {
        val normalised = FarsiNormalizer.normalize(rawQuery)
        if (normalised.isBlank()) return null
        val terms = normalised.split(' ')
            .filter { it.length >= 2 }
            .map { it.replace("\"", "") }
            .distinct()
            .take(MAX_TERMS)
        if (terms.isEmpty()) return null
        return terms.joinToString(" AND ") { t -> if (prefixExpand) "\"$t\"*" else "\"$t\"" }
    }

    /** Escapes a term for a LIKE fallback when FTS5 is unavailable (D-030). */
    public fun escapeLike(term: String): String =
        FarsiNormalizer.normalize(term)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
}

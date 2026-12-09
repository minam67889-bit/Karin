package app.karin.vector

import app.karin.domain.port.ScoredId
import app.karin.domain.port.VectorIndex
import kotlin.math.sqrt

/**
 * Exact, in-memory index. Deliberately the first implementation (ADR-0007): it makes the pipeline
 * and retrieval testable end-to-end before hnswlib exists, and it is the correctness oracle that
 * the ANN implementation must match on fixtures.
 */
public class BruteForceVectorIndex(
    dimension: Int,
    model: String,
) : VectorIndex {

    private var dim: Int = dimension
    private var modelId: String = model
    private val vectors = LinkedHashMap<String, FloatArray>()

    override suspend fun upsert(records: List<Pair<String, FloatArray>>) {
        for ((id, v) in records) {
            require(v.size == dim) { "dimension mismatch: expected $dim, got ${v.size}" }
            vectors[id] = v
        }
    }

    override suspend fun delete(ids: List<String>) { ids.forEach { vectors.remove(it) } }

    override suspend fun search(query: FloatArray, k: Int): List<ScoredId> {
        require(query.size == dim) { "query dimension mismatch" }
        val q = normalise(query)
        return vectors.entries
            .map { (id, v) -> ScoredId(id, dot(q, v)) }
            .sortedByDescending { it.score }
            .take(k)
    }

    override suspend fun rebuild(source: suspend (String) -> FloatArray?) {
        val ids = vectors.keys.toList()
        vectors.clear()
        for (id in ids) source(id)?.let { vectors[id] = it }
    }

    override fun stats(): VectorIndex.Stats =
        VectorIndex.Stats(count = vectors.size, dim = dim, modelId = modelId, isStale = false)

    /** Called when the embedder changes: an index built with another model must not be queried. */
    public fun markStale(newDim: Int, newModelId: String) {
        dim = newDim
        modelId = newModelId
        vectors.clear()
    }

    public companion object {
        public fun normalise(v: FloatArray): FloatArray {
            var sum = 0.0
            for (x in v) sum += x.toDouble() * x
            val norm = sqrt(sum)
            if (norm == 0.0) return v.copyOf()
            return FloatArray(v.size) { (v[it] / norm).toFloat() }
        }

        public fun dot(a: FloatArray, b: FloatArray): Double {
            var s = 0.0
            for (i in a.indices) s += a[i].toDouble() * b[i]
            return s
        }
    }
}

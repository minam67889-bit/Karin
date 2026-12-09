package app.karin.engine.embed

import app.karin.domain.port.Embedder

/**
 * Deterministic, dependency-free embedder used by tests and by the first integration slice.
 * It is NOT a semantic model — retrieval quality measured with it means nothing, which is why the
 * quality gate (TEST_STRATEGY §7) refuses to run against it.
 */
class HashEmbedder(override val dim: Int = 384, override val modelId: String = "hash-embed-v1") : Embedder {

    override suspend fun embed(texts: List<String>): List<FloatArray> = texts.map { text ->
        val v = FloatArray(dim)
        val bytes = text.toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            val idx = ((b.toInt() and 0xFF) * 31 + bytes.size) % dim
            v[idx] += 1f
        }
        app.karin.vector.BruteForceVectorIndex.normalise(v)
    }
}

/**
 * ONNX sentence-transformer — the intended production embedder (ADR/AI_RUNTIME §7, spike S-05
 * chooses the model). Not implemented: it requires the ORT Android dependency and a model file,
 * neither of which can be verified here (see KNOWN_ISSUES KI-03).
 */
class OnnxEmbedder(
    private val modelPath: String,
    override val dim: Int,
    override val modelId: String,
) : Embedder {
    override suspend fun embed(texts: List<String>): List<FloatArray> =
        throw UnsupportedOperationException("ORT embedder lands in P4/S-05 ($modelPath, dim=$dim)")
}

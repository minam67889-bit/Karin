package app.karin.app.speech

import app.karin.app.model.ModelEntry
import app.karin.app.model.ModelManager
import app.karin.engine.llm.NativeEmbedder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Semantic search over the owner's speech (D-077).
 *
 * The owner can ask «چی در مورد قرارداد گفتم» and mean the sentence where they said «امضا نکردم» —
 * no shared term. That is the whole point: term overlap cannot do it, a sentence vector can.
 *
 * Deliberately small:
 * * one embedding model, chosen explicitly (a chat GGUF cannot be used as one);
 * * vectors are computed lazily when a transcript is stored and whenever [index] is called;
 * * cosine similarity is a linear scan — for tens of thousands of sentences that is still a few
 *   milliseconds, and it cannot drift out of sync with the store.
 */
class SemanticIndex(
    private val models: ModelManager,
    private val store: EmbeddingStore,
    private val modelsDir: File,
) {
    private val mutex = Mutex()
    private var embedder: NativeEmbedder? = null
    private var embedderModelId: String? = null

    val available: Boolean get() = NativeEmbedder.supported() && models.activeEmbed() != null

    private suspend fun embedder(): NativeEmbedder? = mutex.withLock {
        val entry = models.activeEmbed() ?: return@withLock null
        val current = embedder
        if (current != null && embedderModelId == entry.id) return@withLock current
        current?.close()
        embedder = null
        embedderModelId = null
        val opened = NativeEmbedder.open(File(modelsDir, entry.fileName))
        if (opened != null) {
            embedder = opened
            embedderModelId = entry.id
        }
        opened
    }

    /**
     * Re-embeds one record, replacing any vector it already had (D-094).
     *
     * Needed because the text can change after it was indexed — the owner corrects a transcript, or adopts a
     * different decode. Leaving the old vector in place would make search answer with the words he just
     * fixed.
     */
    suspend fun reembed(id: String, text: String): Boolean {
        // No outer lock: `embedder()` takes it, and kotlinx's Mutex is not reentrant — wrapping the call in a
        // second withLock would deadlock the caller forever (found by reading, not by shipping).
        val engine = embedder() ?: return false
        if (text.isBlank()) {
            store.delete(id)
            return true
        }
        val vector = engine.embed(listOf(text)).firstOrNull() ?: return false
        store.delete(id)
        store.put(
            StoredVector(
                id = id,
                text = text.take(2_000),
                model = engine.modelId,
                vector = vector,
                atMs = System.currentTimeMillis(),
            ),
        )
        return true
    }

    /** Embeds anything in [items] that has no vector for the active model yet. Returns how many were added. */
    suspend fun index(items: List<Pair<String, String>>): Int {
        val model = models.activeEmbed() ?: return 0
        val engine = embedder() ?: return 0
        val have = store.all().filter { it.model == engine.modelId }.associateBy { it.id }
        var added = 0
        for ((id, text) in items) {
            if (text.isBlank() || have.containsKey(id)) continue
            val vector = engine.embed(listOf(text)).firstOrNull() ?: continue
            store.put(
                StoredVector(
                    id = id,
                    text = text.take(2_000),
                    model = engine.modelId,
                    vector = vector,
                    atMs = System.currentTimeMillis(),
                ),
            )
            added++
        }
        return added
    }

    /** Cosine similarity of [query] against every stored vector of the active model. */
    suspend fun rank(query: String, limit: Int): Map<String, Double> {
        val engine = embedder() ?: return emptyMap()
        if (query.isBlank()) return emptyMap()
        val queryVector = engine.embed(listOf(query)).firstOrNull() ?: return emptyMap()
        val stored = store.all().filter { it.model == engine.modelId && it.vector.size == queryVector.size }
        if (stored.isEmpty()) return emptyMap()
        return stored
            .map { it.id to dot(queryVector, it.vector).toDouble() }
            .filter { it.second > MIN_SCORE }
            .sortedByDescending { it.second }
            .take(limit)
            .toMap()
    }

    suspend fun embedOne(id: String, text: String): Boolean {
        val model = models.activeEmbed() ?: return false
        val engine = embedder() ?: return false
        if (text.isBlank()) return false
        val vector = engine.embed(listOf(text)).firstOrNull() ?: return false
        store.put(StoredVector(id = id, text = text.take(2_000), model = engine.modelId, vector = vector, atMs = System.currentTimeMillis()))
        return true
    }

    fun close() {
        embedder?.close()
        embedder = null
        embedderModelId = null
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    companion object {
        /** Below this, "similar" means the model saw a shared domain, not a shared meaning. */
        const val MIN_SCORE: Float = 0.35f
    }
}

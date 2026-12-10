package app.karin.app.speech

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * One stored vector. The text is kept alongside on purpose: re-embedding after switching models must
 * not require the original record to still exist, and a vector with no way to see what it came from
 * is unauditable.
 */
@Serializable
data class StoredVector(
    val id: String,
    val text: String,
    val model: String,
    val vector: FloatArray,
    val atMs: Long,
)

/**
 * Vectors for the owner's own records, encrypted like everything else (D-077).
 *
 * Stored in the JSON store rather than hnswlib: at a few thousand items a linear dot product is
 * microseconds, and an ANN index would be a second copy of the truth to keep consistent. The
 * `app.karin.vector` module is already there for the day this outgrows linear scan.
 */
class EmbeddingStore(private val store: EncryptedJson) {
    private val name = "embeddings.json"
    private val serializer = ListSerializer(StoredVector.serializer())

    fun all(): List<StoredVector> = store.read(name, serializer, emptyList())

    fun find(id: String): StoredVector? = all().firstOrNull { it.id == id }

    fun put(entry: StoredVector) {
        store.write(name, serializer, all().filterNot { it.id == entry.id } + entry)
    }

    fun delete(id: String) {
        store.write(name, serializer, all().filterNot { it.id == id })
    }

    fun count(): Int = all().size
}

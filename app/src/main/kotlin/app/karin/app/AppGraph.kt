package app.karin.app

import android.content.Context
import app.karin.crypto.KeystoreKeyProvider
import app.karin.data.db.KarinDatabase
import app.karin.engine.embed.HashEmbedder
import app.karin.engine.llm.LlamaEngine
import app.karin.pipeline.InMemoryJobStore
import app.karin.vector.BruteForceVectorIndex
import java.io.File

/**
 * Manual dependency graph (ADR-0001): explicit wiring, no annotation processing, and every
 * substitutable component is created in exactly one place.
 *
 * Milestone 1 wires what can exist without native artefacts; the LLM engine is constructed but
 * [LlamaEngine] reports unavailable until the native library is built, which the UI must surface
 * rather than hide.
 */
class AppGraph(context: Context) {

    private val appContext = context.applicationContext

    val dataDir: File = File(appContext.filesDir, "karin").apply { mkdirs() }

    val keyProvider: KeystoreKeyProvider = KeystoreKeyProvider(
        wrappedKeyFile = File(dataDir, "dek.wrapped"),
    )

    val jobStore: InMemoryJobStore = InMemoryJobStore()

    val vectorIndex: BruteForceVectorIndex = BruteForceVectorIndex(dimension = 384, model = "hash-embed-v1")

    val embedder: HashEmbedder = HashEmbedder()

    val llmEngine: LlamaEngine = LlamaEngine(modelDir = File(dataDir, "models").apply { mkdirs() })

    val database: KarinDatabase? = null   // opened after unlock; see LockViewModel (S-02)

    val supportedAbis: List<String> = android.os.Build.SUPPORTED_ABIS.toList()
    val isArm64: Boolean = supportedAbis.firstOrNull() == "arm64-v8a"
}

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
 * Manual dependency graph (ADR-0001). Built in `Application.onCreate` but does **no** I/O: the
 * database is not opened, no model is loaded and nothing is decrypted until the user unlocks
 * (SYSTEM_ARCHITECTURE §6).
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

    val database: KarinDatabase? = null   // opened after S-02; see KI-02

    val supportedAbis: List<String> = android.os.Build.SUPPORTED_ABIS.toList()
    val isArm64: Boolean = supportedAbis.firstOrNull() == "arm64-v8a"

    /**
     * Unlocks the data key and returns the session. Everything encrypted lives behind this call;
     * if it fails there is no session and therefore no data access path.
     */
    suspend fun unlock(): Result<AppSession> {
        val init = keyProvider.initialise(passphrase = null, requireBiometric = false)
        if (init.isFailure) return Result.failure(init.exceptionOrNull() ?: IllegalStateException("unlock failed"))
        val key = keyProvider.dbKey().getOrElse { return Result.failure(it) }
        return Result.success(AppSession(appContext, this, key))
    }
}

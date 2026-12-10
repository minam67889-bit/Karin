package app.karin.domain.port

import app.karin.common.KarinError
import app.karin.domain.model.MemoryItem
import app.karin.domain.model.Person
import app.karin.domain.model.RawMessage
import app.karin.domain.model.TimelineEntry
import kotlinx.coroutines.flow.Flow

/**
 * Ports are the swap points defined in docs/MODULE_BOUNDARIES.md §3.
 * Implementations live in sibling modules; domain code never imports them.
 */

// ── Model / engine ─────────────────────────────────────────────────────────────

public data class ModelDescriptor(
    val id: String,
    val role: Role,
    val displayName: String,
    val sha256: String,
    val sizeBytes: Long,
    val paramsB: Double?,
    val quant: String?,
    val contextMax: Int,
    val licenseId: String,
    val minRamGb: Int,
) {
    public enum class Role { CHAT, EMBED, ASR, DIARIZE, VAD, SPEAKER }
}

public sealed class VerifyResult {
    public data object Ok : VerifyResult()
    public data class Failed(val reason: String) : VerifyResult()
}

public data class LoadParams(val contextSize: Int, val threads: Int, val batchThreads: Int = 0)

public enum class EngineMode { INTERACTIVE, BATCH }

public sealed class Token {
    public data class Text(val value: String) : Token()
    public data class Finished(val reason: FinishReason, val promptTokens: Int, val completionTokens: Int) : Token()
}

public enum class FinishReason { STOP, LENGTH, CANCELLED, ERROR }

public data class PromptRequest(
    val system: String,
    val blocks: List<ContextBlock>,
    val history: List<Turn>,
    val user: String,
    val maxTokens: Int,
    val grammar: String? = null,
    val temperature: Double = 0.7,
    val template: ChatTemplate = ChatTemplate.CHATML,
)

/**
 * Prompt format. A 3B model fed the wrong template produces fluent nonsense, so the choice is a
 * per-model setting the user can see (D-054) — not something inferred silently.
 */
public enum class ChatTemplate {
    /** Qwen / Yi / most 2024+ instruct GGUFs. */
    CHATML,

    /** Llama 3.x instruct. */
    LLAMA3,

    /** Gemma / Mistral instruct (no special tokens; some builds embed their own). */
    PLAIN,
}

/** A retrievable block. `id` is what the answer cites; `trust` decides how it is labelled. */
public data class ContextBlock(
    val id: String,
    val sourceLabel: String,
    val text: String,
    val trust: TrustLabel,
)

public enum class TrustLabel { OBSERVED, INFERRED }

public data class Turn(val role: Role, val text: String) {
    public enum class Role { USER, ASSISTANT }
}

public interface LlmEngine {
    public fun installed(): List<ModelDescriptor>
    public suspend fun verify(descriptor: ModelDescriptor): VerifyResult
    public suspend fun load(descriptor: ModelDescriptor, params: LoadParams): Result<Unit>
    public fun stream(request: PromptRequest, mode: EngineMode = EngineMode.INTERACTIVE): Flow<Token>
    public suspend fun countTokens(text: String): Int
    public suspend fun unload()
}

public interface Embedder {
    public val modelId: String
    public val dim: Int
    public suspend fun embed(texts: List<String>): List<FloatArray>
}

// ── Storage ────────────────────────────────────────────────────────────────────

public interface MessageRepository {
    public suspend fun upsert(message: RawMessage)
    public suspend fun countUnprocessed(limit: Int): Int
    public suspend fun page(offset: Int, limit: Int): List<RawMessage>
}

public interface MemoryRepository {
    public suspend fun insert(item: MemoryItem)
    public suspend fun update(item: MemoryItem)
    public suspend fun findById(id: String): MemoryItem?
    public suspend fun findByKind(kind: app.karin.domain.model.MemoryKind, limit: Int): List<MemoryItem>
    public suspend fun activeWithoutProvenance(limit: Int): List<MemoryItem>
}

public interface PersonRepository {
    public suspend fun upsert(person: Person)
    public suspend fun byTelegramId(telegramUserId: Long): Person?
    public suspend fun search(prefix: String, limit: Int): List<Person>
}

public interface TimelineRepository {
    public suspend fun insert(entry: TimelineEntry)
    public suspend fun window(fromMs: Long, toMs: Long, limit: Int): List<TimelineEntry>
}

public data class ScoredId(val id: String, val score: Double)

public interface VectorIndex {
    public suspend fun upsert(records: List<Pair<String, FloatArray>>)
    public suspend fun delete(ids: List<String>)
    public suspend fun search(query: FloatArray, k: Int): List<ScoredId>
    public suspend fun rebuild(source: suspend (String) -> FloatArray?)
    public fun stats(): Stats

    public data class Stats(val count: Int, val dim: Int, val modelId: String, val isStale: Boolean)
}

public interface SearchRepository {
    public suspend fun keyword(query: String, limit: Int): List<ScoredId>
}

// ── Crypto ────────────────────────────────────────────────────────────────────

public sealed class KeyStatus {
    public data object Uninitialised : KeyStatus()
    public data object Locked : KeyStatus()
    public data class Unlocked(val level: Level) : KeyStatus() {
        public enum class Level { DEVICE, BIOMETRIC, PASSPHRASE }
    }
}

public interface KeyProvider {
    public suspend fun status(): KeyStatus
    public suspend fun initialise(passphrase: CharArray?, requireBiometric: Boolean): Result<Unit>
    public suspend fun unlock(): Result<KeyStatus>
    public suspend fun dbKey(): Result<ByteArray>
    public suspend fun lock()
}

# MODULE_BOUNDARIES

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Purpose:** define the Gradle module graph, the public API of each module, the invariants each API guarantees, and the rules that keep components replaceable.

---

## 1. Module graph

```
:app                          (single Activity, Compose nav host, DI wiring)

:feature-chat                 conversation UI + ViewModel
:feature-people               people, relationships
:feature-timeline             events/decisions/promises timeline
:feature-search               hybrid search UI
:feature-capture              manual note, audio capture UI, consent
:feature-telegram             login, sync status, per-chat AI toggles
:feature-settings             models, storage, data map, export/delete, reliability
:feature-agent                tool confirmations, audit viewer

:core-domain                  entities, use cases, policies, error types   (pure Kotlin)
:core-common                  Result/KarinError, ULID, time, UntrustedText, i18n keys

:core-data                    Room3 schema, DAOs, migrations, repositories
:core-data-vector             VectorIndex port + hnswlib JNI impl
:core-data-search             FTS5 query builder + hybrid ranker (RRF)
:core-data-blob               Tink AEAD blob store
:core-crypto                  KeyProvider, Keystore wrapper, passphrase KDF, rotation
:core-pipeline                job journal, stage state machine, scheduler
:core-platform                FGS controllers, WorkManager, thermal/battery monitor
:core-diagnostics             local ring-buffer logs, export

:engine-llm                   LlmEngine port + llama.cpp JNI impl + model registry/verify
:engine-speech                AsrEngine/VadEngine/Diarizer/SpeakerEncoder ports + sherpa impl
:engine-embed                 Embedder port + ORT impl (+ static-embedder fallback)

:sync-telegram                TDLib wrapper, auth flow, backfill state machine, mapper
:agent                        tool registry, validators, capability gate, executor, audit
:memory                       extraction prompts, consolidation, provenance rules, retrieval assembly

:native-llama                 prebuilt .so per ABI (submodule/pinned build)
:native-speech                sherpa-onnx AAR (pinned artefact)
:native-tdlib                 TDLib AAR built in our CI (pinned commit)
```

**Allowed edges** (enforced by a CI module-graph check):

```
:feature-* → :core-domain, :core-common, (feature-specific engine ports only via DI)
:core-domain → :core-common
:memory, :agent → :core-domain, :core-data (via repository ports), :core-common
:core-data-* → :core-common
:engine-* → :core-common   (never :core-data, never :core-domain)
:sync-telegram → :core-common, :core-crypto (key), (writes via :core-data repo ports)
:core-pipeline → :core-data, :core-platform
:app → everything (wiring only)
```

**Forbidden edges:** `:core-domain → :core-data` (domain defines ports, data implements), `:engine-* → :core-data` (engines must be pure), any `:feature-* → :engine-*` (must go through domain use cases), and any dependency from `:core-common` to anything.

---

## 2. Why this graph (and not fewer modules)

- **One module per *substitutable* component.** `engine-llm`, `engine-speech`, `engine-embed`, `core-data-vector` each exist because Stage 1 produced a real alternative for each (LiteRT-LM, whisper.cpp, model2vec, ObjectBox/sqlite-vec). A module per decision is what makes the decision reversible.
- **No module per screen.** Features are grouped by user job, not by composable; splitting further would create a graph nobody can hold in their head on a project with one developer.
- **`:core-domain` is pure Kotlin** (no Android, no native). This is what makes the memory/agent logic unit-testable on the JVM at high speed — the single highest-leverage testability decision in the design.

---

## 3. Ports (the APIs that matter)

All ports are interfaces in `:core-domain` (or in `:core-common` when infra-level). Implementations are bound with a manual DI graph (`:app`), not annotation processing — one less build tool, and swap points are explicit.

### 3.1 `LlmEngine` (`:engine-llm`)

```kotlin
interface LlmEngine {
    suspend fun load(model: ModelHandle, params: LoadParams): EngineSession
    fun availableModels(): List<ModelDescriptor>          // from local registry only
    suspend fun verify(descriptor: ModelDescriptor): VerifyResult   // sha256 + size + arch
    suspend fun unload()
    data class LoadParams(val contextSize: Int, val threads: Int, val mode: EngineMode)
}

interface EngineSession : AutoCloseable {
    fun stream(req: PromptRequest): Flow<Token>            // cold; cancellation => abort_callback
    suspend fun countTokens(text: String): Int
    fun contextUsage(): ContextUsage
    suspend fun embed(texts: List<String>): List<FloatArray>? // null if model has no embedding head
    val mode: EngineMode                                    // INTERACTIVE | BATCH
}
```

**Invariants:** only one `EngineSession` may exist per process; `stream` is single-consumer; `close()` releases native memory before returning; a `Batch` session must not be opened while `INTERACTIVE` is live (the lease enforces this); `stream` never throws for model refusal — it emits `Token.Finished(reason)`.

### 3.2 `AsrEngine` / `VadEngine` / `Diarizer` / `SpeakerEncoder` (`:engine-speech`)

```kotlin
interface VadEngine { fun feed(pcm: ShortArray): List<VadEvent> }   // SpeechStart/End/Probability
interface AsrEngine { suspend fun transcribe(audio: EncryptedAudioRef, lang: Lang?): Transcript }
interface Diarizer  { suspend fun diarize(audio: EncryptedAudioRef): List<SpeakerSegment> }
interface SpeakerEncoder { suspend fun embed(audio: EncryptedAudioRef, seg: TimeRange): Voiceprint
                           suspend fun match(v: Voiceprint, enrolled: List<EnrolledVoice>): MatchResult }
```

**Invariants:** `transcribe` returns segment-level timestamps and a `langConfidence`; it must not return text without at least one time range; `diarize` returns *anonymous* speaker indices and never identities; identity association happens in `:memory` using `SpeakerEncoder.match`, so the biometric step is a separate, auditable call.

### 3.3 `Embedder` (`:engine-embed`)

```kotlin
interface Embedder {
    val dim: Int
    val modelId: String        // must match vector rows; mismatch => REINDEX
    suspend fun embed(texts: List<String>): List<FloatArray>
    suspend fun warmUp()
}
```
**Invariant:** vectors are L2-normalised at write time (so cosine == dot). `dim`/`modelId` stored with every vector row.

### 3.4 `VectorIndex` (`:core-data-vector`)

```kotlin
interface VectorIndex {
    suspend fun upsert(items: List<VectorRecord>)   // id = memory_item id (opaque string)
    suspend fun delete(ids: List<String>)
    suspend fun search(query: FloatArray, k: Int, filter: VectorFilter?): List<ScoredId>
    suspend fun rebuild(from: VectorSource)         // full re-embed from DB
    fun stats(): IndexStats                         // size, count, dim, modelId, isStale
}
```
**Invariants:** the index is *not* authoritative — `rebuild()` from `vector` table must always succeed; a `modelId`/`dim` mismatch makes the index `isStale=true` and search falls back to keyword-only.

### 3.5 `KeyProvider` (`:core-crypto`)

```kotlin
interface KeyProvider {
    suspend fun status(): KeyStatus                 // Uninitialised | Locked | Unlocked(level)
    suspend fun initialise(passphrase: CharArray?): Unit
    suspend fun unlock(biometricPrompt: BiometricGate?): KeyStatus
    suspend fun dbKey(): ByteArray                  // SQLCipher raw key (never logged)
    suspend fun newDek(purpose: BlobPurpose): Dek    // for Tink AEAD blobs
    suspend fun lock()
}
```
**Invariants:** keys live in `CharArray`/`ByteArray` wiped after use; `dbKey()` returns a copy the caller must zero; no key ever crosses into `:feature-*`.

### 3.6 Repository ports (`:core-domain` ← `:core-data`)

`MessageRepository`, `MemoryRepository`, `PersonRepository`, `EventRepository`, `TimelineRepository`, `AuditRepository`, `JobRepository`, `ModelRegistry`, `SearchRepository`, `BlobRepository`, `SettingsRepository`.

Rules: **no DAO leaks**; all writes go through transaction-scoped use cases; reads return immutable domain models with `Provenance` embedded; paging via `PagingSource` or cursor, never full-table lists.

### 3.7 `ToolExecutor` (`:agent`)

```kotlin
interface Tool {
    val spec: ToolSpec                     // name, description, JSON schema (strict)
    val risk: RiskClass                    // READ_ONLY | MUTATING | EGRESS | DESTRUCTIVE
    suspend fun execute(args: ValidatedArgs, cap: CapabilityGrant): ToolResult
}
interface ToolExecutor {
    suspend fun propose(call: RawToolCall, ctx: AgentContext): ProposalOutcome
    // -> Denied(reason) | NeedsConfirmation(preview) | Executed(result, auditId)
}
```
**Invariants:** `execute` is only reachable through `propose`; `RawToolCall` cannot be constructed outside `:agent` except by the model-output parser; every outcome writes an audit row in the same transaction as any side effect where possible.

### 3.8 `Pipeline` / job journal (`:core-pipeline`)

```kotlin
interface Pipeline {
    suspend fun enqueue(stage: Stage, target: TargetRef, priority: Priority): JobId
    suspend fun runPending(lease: WorkLease)       // invoked by WorkManager/FGS
    fun observe(): Flow<PipelineStatus>
}
```
**Invariant:** every stage implementation is idempotent for a given `(stage, targetRef, version)`; the journal is the only place that knows a job is "in flight".

---

## 4. Data crossing boundaries

| Boundary | Payload | Rule |
|---|---|---|
| TDLib → `:sync-telegram` | `TdApi.Update` objects | must be **copied** into our types immediately; TDLib objects are not retained |
| `:sync-telegram` → DB | `RawMessage` | wrapped as `UntrustedText` on construction, at the edge |
| DB → `:memory` | `SourceBatch` | provenance ids mandatory |
| `:memory` → LLM | `ContextPack` | every block carries `sourceId` + `trustLevel`; untrusted blocks are rendered inside delimiters and never in the instruction section |
| LLM → `:agent` | `RawToolCall` | parsed by a strict parser; unknown fields rejected; **never** accepted from chat text |
| `:agent` → tools | `ValidatedArgs` + `CapabilityGrant` | constructed only by the validator/gate |
| any → UI | domain models | no strings from source data may be interpreted as markup/commands |

**`UntrustedText` is the type-level defence:** a value class wrapping `String` that can only be created at ingestion edges. APIs that require instructions (`PromptRequest.system`) do not accept `UntrustedText`, so "message content became a system prompt" is a compile error, not a review finding.

---

## 5. Replaceability matrix (what a swap costs)

| Swap | Touches | Not touched | Cost |
|---|---|---|---|
| llama.cpp → LiteRT-LM | `:engine-llm` impl + model registry format + grammar emitter | domain, data, UI, agent | **M** (ADR-0002 gate) |
| sherpa-onnx → whisper.cpp (+Silero + custom diarizer) | `:engine-speech` impl | pipeline stages, UI | **M–L** (loses diarization/speaker-ID with one dependency) |
| hnswlib → ObjectBox / sqlite-vec | `:core-data-vector` impl | everything else | **S–M** |
| ONNX embedder → model2vec | `:engine-embed` impl + `REINDEX` | retrieval, UI | **S** |
| Room3 → SQLDelight | `:core-data` | domain (ports) | **M** |
| Sideload → store distribution | `:core-platform`, manifests | features | **S** |

A swap costing more than "one module + one migration" is a signal that a boundary leaked.

---

## 6. Naming and packaging conventions

- Package root `app.karin.*`; module package mirrors module name (`app.karin.engine.llm`).
- No `utils` package. Every helper belongs to a named concept (`app.karin.common.text.FarsiNormalizer`).
- Public API surface of a module = `api/` package only; everything else `internal`. Enforced with explicit API mode where practical.
- Every port has a **fake** in `src/testFixtures` — required, not optional (see `TEST_STRATEGY.md`).
- Native code lives only in `:native-*` and `:engine-*`; no `System.loadLibrary` outside those.

---

## 7. Boundary anti-patterns explicitly rejected

| Anti-pattern | Why rejected here |
|---|---|
| A single `:data` module with DAOs + network + parsing | killed testability and made the SQLCipher/Room swap impossible |
| Passing `TdApi.*` objects into domain | couples the whole app to TDLib's generated types and blocks any transport change |
| Letting the LLM call DAOs directly (function-calling into repositories) | bypasses capability checks; this is precisely how prompt injection becomes data loss |
| A global `ModelManager` singleton used by UI and pipeline | hides the lease/preemption rule that keeps RAM within budget |
| One `SearchEngine` that internally decides keyword vs semantic | makes degradation (no vectors yet) untestable |

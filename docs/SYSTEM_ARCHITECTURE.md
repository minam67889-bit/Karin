# SYSTEM_ARCHITECTURE

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Companions:** `MODULE_BOUNDARIES.md` (APIs), `DATA_MODEL.md` (schema), `AI_RUNTIME.md` (engine), `AUDIO_PIPELINE.md`, `TELEGRAM_INTEGRATION.md`, `AGENT_SECURITY.md`, `THREAT_MODEL.md`

---

## 1. Architectural stance

Five decisions define the shape of the system. Everything else follows.

| # | Stance | Why (evidence) |
|---|---|---|
| A1 | **One process, one APK, no IPC services** | Every subsystem is native-heavy (LLM, ONNX, TDLib, SQLCipher). Splitting into `:process`es would duplicate RSS for the same libraries, complicate Keystore key sharing, and add failure modes with zero benefit on a 12 GB phone. ADR-0003 |
| A2 | **One encrypted database is the single source of truth** | Encryption promise + delete/export guarantees. Derived artifacts (vectors, FTS, summaries) are *rebuildable projections*, never authoritative. ADR-0006/0007/0008 |
| A3 | **Everything long-running is a resumable job with a journal row** | Android kills processes; TDLib backfill can take hours; a 4B model cannot be reloaded per item. ADR-0014 |
| A4 | **Untrusted data has a type, not a convention** | `UntrustedText` wrapper + rendering rules prevent "message text became agent instruction". ADR-0010 |
| A5 | **Seams are interfaces, not modules of convenience** | Engine/runtime substitution (llama.cpp↔LiteRT-LM, sherpa↔whisper, hnsw↔ObjectBox) must be a build decision. ADR-0002/0004/0007 |

---

## 2. System context

```mermaid
graph TB
  User([User])
  subgraph Device["Huawei Pura 70 — Android 12/API 31, arm64, 12 GB"]
    App["Karin APK"]
    Keystore["Android Keystore<br/>(hardware-backed)"]
    TDLib["TDLib (own AAR)<br/>encrypted local store"]
    Files["app-private files<br/>models · audio blobs · exports"]
  end
  TG[(Telegram DCs)]
  ModelHost[(Model host / local file)]

  User -->|UI, consent, confirmations| App
  App <--> Keystore
  App <--> TDLib
  TDLib <-->|MTProto, TLS| TG
  App <--> Files
  App -.->|user-initiated only, hash-pinned| ModelHost
```

**Network boundary rule:** exactly two outbound capabilities exist — (a) TDLib's MTProto transport, (b) the model downloader. Everything else is forbidden by manifest, lint rule and code review (ADR-0013). There is no analytics, no crash uploader, no update check, no time-sync call.

---

## 3. Container / layer view

```mermaid
graph TB
  UI["UI layer<br/>Compose screens · ViewModels<br/>:feature-*"]
  DOM["Domain layer<br/>use cases · entities · policies<br/>:core-domain"]
  subgraph Data["Data layer"]
    DB[("SQLCipher DB<br/>Room3 + FTS5")]
    VEC["Vector index<br/>hnswlib JNI (rebuildable)"]
    BLOB["Blob store<br/>Tink AEAD files"]
    KDB[("TDLib DB")]
  end
  subgraph Engines["Local engines (native)"]
    LLM["llama.cpp JNI"]
    SPCH["sherpa-onnx AAR"]
    EMB["embedder (ORT)"]
  end
  subgraph Platform["Platform services"]
    FGS["Foreground services<br/>Recording · Sync · Pipeline"]
    WM["WorkManager"]
    KS["Keystore + BiometricPrompt"]
  end
  UI --> DOM --> Data
  DOM --> Engines
  FGS --> DOM
  WM --> FGS
  DB --- KS
  BLOB --- KS
```

**Strict dependency rule:** `:feature-* → :core-domain → :core-data-* / :engine-* → :core-crypto / :core-platform`. No feature module may touch an engine or DAO directly. Enforced by a Gradle module-graph check in CI (`MODULE_BOUNDARIES.md` §2).

---

## 4. Process and threading model

Single process, four thread pools, one rule per pool:

| Pool | Owner | Contents | Rule |
|---|---|---|---|
| **Main** | UI | Compose, ViewModels (state only) | never blocks >16 ms; no I/O, no native calls |
| **`llm-single`** (1 thread, high priority) | `:engine-llm` | `llama_decode`, template rendering | **exactly one inference at a time**; batch jobs yield to interactive |
| **`audio-rt`** (1 thread, `THREAD_PRIORITY_AUDIO`) | `:engine-speech` | `AudioRecord` read loop, VAD | never allocates in the loop; fixed ring buffer |
| **`io-default`** (N) | `:core-data`, `:sync-telegram` | SQLite, files, TDLib calls, downloads | all DB writes inside transactions |

Coroutines/Flows for composition; `Mutex`/`Semaphore` for engine access; `AtomicBoolean` cancellation flags checked at token boundaries (llama.cpp exposes an abort callback — verified in `llama.h` usage in the Android demo).

**Backpressure contracts:** LLM → UI token Flow uses `buffer(capacity=64, DROP_OLDEST)` only for display; assembly for storage is lossless. ASR segments → pipeline use `Channel(capacity=32)` with producer suspension (a dropped segment is data loss).

---

## 5. Storage topology

| Store | Location | Protection | Authoritative? |
|---|---|---|---|
| Primary DB | `files/karin/karin.db` (SQLCipher) | AES-256 page encryption, key from Keystore-wrapped KEK | **Yes** for memory, timeline, messages, audit |
| Vector index | `files/karin/index/hnsw.bin` | inherits DB encryption by storing vectors **in** the DB; file holds only the graph structure with per-node opaque IDs | No — rebuildable |
| Audio blobs | `files/karin/audio/<ulid>.m4a` | Tink streaming AEAD, per-file DEK | Source-of-truth for transcripts before deletion |
| Exports | `files/karin/export/*.karin` | Tink AEAD, passphrase-derived key | No |
| Models | `files/karin/models/<sha256>.gguf` | not secret; hash-pinned, read-only | No |
| TDLib DB | `files/tdlib/` | TDLib's own encryption + key from Keystore | Yes for Telegram raw state |
| Temp | `cache/pipeline/` | plaintext **forbidden**; only encrypted temp or in-memory | No |

**Invariants** (tested, not aspirational):
- I1: no plaintext personal data outside the two encrypted stores.
- I2: vector index and FTS are droppable — a `REINDEX` job rebuilds both from the DB.
- I3: TDLib DB and primary DB share no key material.
- I4: deleting a source cascades to derived items, FTS rows, vector rows and blobs in one transaction + post-commit cleanup.

---

## 6. Boot sequence (cold start)

```
1. Application.onCreate      → crash-safe init, no I/O beyond reading config
2. Splash (Compose)          → KeyProvider.status()  [locked | unlocked-device | unlocked-pass]
3. Unlock gate               → BiometricPrompt or passphrase → derive/unwrap DB key
4. DB open                   → SQLCipher open, verify schema version, run migrations
5. Reconcile                 → scan journal: RUNNING rows older than process start ⇒ mark INTERRUPTED
6. Deferred work             → WorkManager.enqueueUniqueWork for pending pipeline stages
7. Optional engine warm-up   → only if user opened Chat (never at boot; battery)
8. Home                      → entries, last conversations, sync status
```

Step 5 is the recovery contract: **no job is ever "lost"**, only marked interrupted and re-scheduled. Step 7 encodes "never warm the model at boot" — a 3B model load is 1–3 s and ~2 GB of page cache; doing it at launch would make the app feel broken.

---

## 7. Data flows

### 7.1 Telegram → memory (F1)
```mermaid
sequenceDiagram
  participant T as TDLib
  participant S as sync-telegram
  participant J as journal
  participant D as DB
  participant P as pipeline
  participant E as embedder
  T->>S: updateNewMessage / getChatHistory page
  S->>S: classify (text/photo/doc/service) · drop media by default
  S->>D: upsert raw_message (untrusted, hash-deduped)
  S->>J: enqueue EXTRACT for message batch
  P->>D: read batch → LLM extract (constrained JSON)
  P->>D: insert memory_item + provenance (OBSERVED/INFERRED)
  P->>E: embed new items → vectors
  E->>D: insert vector row
  P->>J: stage = INDEXED (or FAILED + retry_at)
```
Properties: idempotent (content hash), resumable (cursor + journal), rate-limited (ingest budget), and **never** executes anything the message says.

### 7.2 Microphone → transcript (F2)
`AudioRecord 16 kHz mono PCM` → VAD gate → segmenter → Opus/AAC encode (encrypted) → ASR → diarization → speaker attribution → summary/extraction → embeddings. Detailed in `AUDIO_PIPELINE.md`. Consent state is checked at every stage, not only at start.

### 7.3 Query → answer with sources (F3)
```
user text → (a) FTS5 query  +  (b) embed(query) → HNSW top-k  →  RRF fusion
          → (c) expand via people/events joins (graph-as-tables)
          → context assembler (token budget, dedupe, provenance headers)
          → llama.cpp stream → answer, with [S1..Sn] markers resolved from context ids
```
Every answer carries a `context_manifest` (ids + hashes) stored with the message, so "why did it say that?" is answerable later.

### 7.4 Agent action (F4)
```
user intent → planner prompt (tools schema) → constrained JSON (GBNF)
   → ToolCallValidator (schema) → CapabilityGate (grant? scope? expiry?) 
   → ConfirmationUI (if mutating/egress) → Executor → AuditLog → result to model
```
Denied calls are fed back to the model as a typed refusal, and shown to the user. Details: `AGENT_SECURITY.md`.

---

## 8. Failure and recovery matrix

| Failure | Detection | Behaviour |
|---|---|---|
| Process killed mid-ASR | journal row `RUNNING` older than start | resume from last committed segment hash; audio file intact |
| Process killed mid-LLM extraction | same | re-run batch; extraction is idempotent per `(source_id, extractor_version)` |
| TDLib disconnected / `FLOOD_WAIT` | TDLib error object | exponential backoff with server-specified wait; state = `needs-network` |
| Model file corrupted | SHA-256 on load | refuse, mark model invalid, offer re-download |
| DB key unavailable (biometric changed) | Keystore `UserNotAuthenticated`/`KeyPermanentlyInvalidated` | locked state with explained recovery paths (`KNOWN_LIMITATIONS.md` L-04) |
| Disk full during recording | pre-flight + runtime check | stop recording, keep partial, notify, never truncate existing data |
| Thermal throttling | `PowerManager.getCurrentThermalStatus()` | reduce decode threads, drop batch job to deferred, keep interactive floor |
| Low memory (LMK kill) | `onTrimMemory` + process death | drop engine (unload model) before being killed; pipeline is journaled |
| Corrupted DB (rare) | `SQLiteException` on open | preserve file, offer export attempt, never auto-delete |

---

## 9. Performance budget allocation (how the totals in PRODUCT_SPEC are met)

| Budget | Allocation |
|---|---|
| ≤ 2.4 GB chat peak | LLM 3B Q4: ~1.9 GB weights + ~250 MB KV (4k ctx) + ~150 MB runtime/threads + ~100 MB app/UI |
| ≤ 1.6 GB pipeline peak | ASR model 150 MB + embedder 120 MB + diarization 60 MB + SQLite page cache 64 MB + journal/UI 200 MB (no LLM resident — batch LLM stages run sequentially, never alongside chat) |
| ≤ 200 ms search | FTS5 MATCH on 100k rows (~20 ms) + HNSW 100k×384 (~15 ms) + RRF + hydration (~60 ms) + margin |
| ≤ 7 %/h transcription | 4 little cores via `THREAD_PRIORITY_BACKGROUND`, RTF 0.5, no screen wake, no network |
| ≤ 120 MB APK | llama.cpp (+KleidiAI) ~25 MB/ABI, sherpa-onnx+ORT ~45 MB, TDLib ~15 MB, SQLCipher ~3 MB, app+DEX ~25 MB — **spike S-01 must confirm** |

**Mutual exclusion rule that makes the budgets real:** the LLM is a *singleton with a lease*. Batch jobs acquire the lease in "background" mode (fewer threads, `nice`d) and must release within 90 s of an interactive request. Chat preempts; batch never runs while the mic is recording.

---

## 10. What runs in the background — and what does not

| Work | Mechanism | Reality on API 31 + HarmonyOS 4.2 |
|---|---|---|
| Telegram backfill/sync | Foreground service (`dataSync` declared; `microphone` only when recording) | allowed while service runs; can be killed by Huawei power manager unless the user whitelists — surfaced in the reliability flow |
| Recording (user-initiated) | Foreground service (`microphone`) started **from UI** | allowed (FGS-from-background is restricted since API 31) |
| Scheduled/automatic recording | — | **Not supported.** Would require background FGS start; unreliable and legally risky. Documented as a limitation, not a bug. |
| ASR/diarization of backlog | WorkManager (charging + idle constraints) | runs in ~10 min JobScheduler windows; resumable by design |
| Embedding/indexing | WorkManager, expedited where allowed (quota-limited) | same |
| Model download | WorkManager + user-visible FGS for large files | resumes across process death |
| Live message updates | TDLib while a service is alive; otherwise on next app open | no push without GMS/HMS; **no FCM** |
| Memory extraction | WorkManager, LLM lease in background mode | may defer under battery saver |

This table is the honest answer to "identify features that cannot reliably run in the background": **always-on listening, scheduled silent recording, and real-time push are out**.

---

## 11. Cross-cutting concerns

- **Config**: single immutable `AppConfig` (feature flags, budgets, model registry) read at start; no remote config.
- **Observability**: local-only ring-buffer diagnostics (`diagnostics` table, no message text, 7-day retention, user-exportable). No metrics leave the device.
- **Time**: all timestamps UTC `Instant`; local timezone only at render; TDLib times normalised; clock-skew handled by storing both `observed_at` and `device_at`.
- **IDs**: ULID (sortable, non-guessable order but not secret) for entities; `sha256` content hash for dedupe; never expose TDLib ids as our ids (kept in `source_ref`).
- **Errors**: typed `KarinError` (Transient/Permanent/NeedsUserAction), each with a UI mapping; no silent catch.
- **Localisation**: `fa`, `en` at minimum; RTL-correct Compose; no text baked into native layers.

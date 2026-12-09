# IMPLEMENTATION_LOG

**Project:** Karin — local-first Android Personal AI
**Stage:** 3 — Implementation
**Branch:** `arena/6c01bef3-karin`
**Current milestone:** M1 (Android foundation) — **IN_PROGRESS**

This is an append-only engineering log: what was built, in what order, what was *verified*, and
what was **not**. It exists because the honest answer to "is it done?" cannot be reconstructed
from a diff.

> **Environment caveat, stated once and assumed everywhere.** The workspace used for this stage
> has **no JDK, no Gradle, no Android SDK, no NDK, no CMake and no access to Maven/Google/Gradle
> repositories**. Therefore **no Kotlin file in this repository has ever been compiled, no test has
> ever been executed by a test runner, and no APK exists.** Every code-level claim below is a
> design claim plus inspection, not an executed result. See `TEST_RESULTS.md` TR-00 and
> `KNOWN_ISSUES.md` KI-01.

---

## 2026-12-09 · M1.1 — Project skeleton and module boundaries

**Goal:** a real multi-module Gradle project whose module graph *is* the architecture
(`docs/MODULE_BOUNDARIES.md`), so boundary violations are compile errors rather than review notes.

Done:

- `settings.gradle.kts` with 15 included modules, `build.gradle.kts`, `gradle.properties`
  (configuration cache, non-transitive R, `android.useAndroidX`, arm64-only ABI filter defaults),
  `gradle/libs.versions.toml` version catalog (28 library coordinates, 6 plugin aliases).
- `.gitignore` extended for `native/`, `*.gguf`, keystores, `local.properties`, `.cxx/`.
- `.editorconfig` (Kotlin official style, 4-space, LF).

Decisions recorded: D-043 (Kotlin 2.x + explicit API mode in library modules), D-044 (no Hilt —
manual graph), D-045 (`native/` is fetched, never committed).

**Verified:** module directories exist for every declared include (`scripts/check-invariants.sh`
— executed, PASS). Nothing compiled.

## 2026-12-09 · M1.2 — `core-common` and `core-domain`

- `core-common`: `Ulid` (Crockford base32, monotonic within a millisecond), `UntrustedText`
  (normalisation + control-character policy for anything model-generated), `KarinError`
  (`Transient`/`Permanent`/`Consent`, so retry logic is not string matching), `KarinClock`
  (injectable time), `FarsiNormalizer` (ي→ی, ك→ک, Persian/Arabic digits, ZWNJ, diacritics,
  tatweel) — required because Persian text arrives from Telegram, ASR and the LLM in three
  different normalisation states.
- `core-domain`: `MemoryItem` (with init-time invariants: `INFERRED` requires an extractor model
  id, provenance non-empty, confidence in `0..1`), `SourceRef`, `Provenance`, `Commitment`,
  `Person`, `TimelineEntry`, `RawMessage` (sha256 `contentHash`), and the ports
  (`LlmEngine`, `Embedder`, `VectorIndex`, `KeyProvider`, repositories, `ModelDescriptor`,
  `PromptRequest`, `ContextBlock`, `TrustLabel`).

Why the invariant-holding constructor and not a validator service: an invalid `MemoryItem` should
be unrepresentable, not "validated somewhere".

**Verified:** 19 unit tests written (`UlidTest` 5, `FarsiNormalizerTest` 6, `UntrustedTextTest` 3,
`MemoryItemTest` 5) — **not executed**.

## 2026-12-09 · M1.3 — `memory` (extraction contract, validator, consolidation, context assembly)

- `ExtractionContract`: the strict JSON shape the local model must emit + a hand-written **GBNF
  grammar** so decoding is constrained rather than hoped for. Strict decoding is the primary
  anti-hallucination mechanism; validation is the second line.
- `ExtractionValidator`: refuses items whose quote is not present in the source
  (`QUOTE_NOT_FOUND`), refuses unknown source ids/kinds, normalises Persian before matching,
  recomputes confidence (`0.15 + 0.45·quoteMatch + 0.25·modelConf + 0.15·sourceTrust`, clamped
  ≤ 0.95 — a model may never declare certainty), rejects relative dates ("next Friday") because
  they are not resolvable later.
- `Consolidator`: `Add` / `Merge` / `Supersede` / `Conflict` / `Duplicate`, with the rule that a
  user-asserted fact is never overwritten by an inferred one, and two model claims that disagree
  while both exceed 0.6 become `Conflict` instead of silently picking a winner.
- `ContextAssembler`: builds the `ContextPack` under a token budget (2048 total, 200 reserved for
  core facts, 20 % for history), fences every retrieved item as
  `<data id=… src=… trust=…>` — prompt-injection containment at the *format* level — and returns
  `citedIds` so the UI can show what a claim came from.

**Verified:** 17 unit tests written (`ExtractionValidatorTest`, `ConsolidatorTest`,
`ContextAssemblerTest`) — **not executed**.

## 2026-12-09 · M1.4 — `agent` (tool execution under explicit permission)

- 8-tool closed set (`search_memory`, `get_person`, `get_timeline`, `summarize_thread`,
  `create_reminder`, `search_telegram`, `send_telegram_message`, `export_conversation`);
  `send_telegram_message` is **registered but disabled**.
- `ArgValidator` (typed, rejects extra and unknown args — an extra arg is an injection signal),
  `CapabilityGate` (deny-by-default scoped grants with expiry), `ToolExecutor` with a fixed
  decision order: validate → compiled-in disabled check → capability → rate limits → confirmation
  → execute, and exactly one audit row per proposal (args are **digested**, never stored raw).
- Limits: 3 proposals per turn, 20 calls per 10 minutes, 5 sends per hour, 3 denials → tools off.

**Verified:** 13 security tests written (`AgentSecurityTest`) — **not executed**.

## 2026-12-09 · M1.5 — `core-data-search`, `core-data-vector`, `core-pipeline`

- `HybridSearch`: Reciprocal Rank Fusion (k = 60) over the FTS arm and vector arm, plus the
  documented linear blend; `FtsQueryBuilder` normalises and quotes terms so FTS operator syntax
  cannot be injected, with a `LIKE` fallback that escapes `%`/`_`.
- `BruteForceVectorIndex`: exact index — the correctness oracle for the future hnswlib
  implementation, and it keeps the retrieval pipeline testable before C++ exists (D-046).
- `JobJournal`: stage/state machine, idempotent enqueue keyed by `(stage,target,version)`,
  lease + retry + `reconcileInterrupted()` for the process-kill case. In-memory implementation
  now, Room-backed next (D-047).

**Verified:** 20 tests written (`HybridSearchTest`, `BruteForceVectorIndexTest`,
`JobJournalTest`) — **not executed**.

## 2026-12-09 · M1.6 — `engine-llm` and the native seam

- `SchemaToGbnf`: turns the tool JSON schema into a grammar, so an unknown tool or unknown
  argument is *ungeneratable* rather than merely rejected.
- `ModelRegistry` + `HardwareFit` (≤ 4.0 / 3.0 / 2.0 / 1.0 B params for ≥ 11 / ≥ 8 / ≥ 6 / < 6 GB
  RAM), Ed25519-signed `assets/models.json`, sha256 re-verified at load.
- `LlamaEngine`: single session behind a `Mutex`, `callbackFlow` streaming with cancellation,
  `PromptComposer` (system + context blocks + history under budget), native absence reported as
  `LLM_NATIVE_MISSING` instead of a crash.
- `src/main/cpp/CMakeLists.txt` + `jni_bridge.cpp`: `loadModel`/`unload` implemented against the
  documented `llama.h`; the **token loop is intentionally a `TODO(S-01)`** — see below.

**Explicitly not claimed:** the streaming engine does not work yet. The token loop requires
reconciliation with the pinned llama.cpp commit (`5e01c72…`) which cannot be compiled here. This is
spike **S-01** and is listed as KI-04.

## 2026-12-09 · M1.7 — `core-crypto`, `core-data`, `core-platform`

- `KeystoreKeyProvider`: KEK in AndroidKeyStore (AES-256-GCM, optional biometric binding), DEK
  wrapped in a private file, `dbKey()` hands out a copy. Passphrase mode is refused, not faked
  (D-023 deferred).
- `BlobCipher`: Tink AEAD for small blobs; streaming API throws
  `UnsupportedOperationException` rather than silently buffering gigabytes.
- Room entities for `person`, `person_identity`, `chat`, `message`, `memory_item`,
  `memory_provenance`, `job`, `tool_audit` with the DDL names from `docs/DATA_MODEL.md`;
  SQLCipher via `SupportOpenHelperFactory`. **Room 3 + SQLCipher has never been compiled together
  here** — spike S-02 (KI-02).
- `ReliabilitySetup`: EMUI battery-optimisation check and the user guidance list, because "it died
  in the background" is an EMUI product truth, not a bug we can silently fix.

**Verified:** nothing at runtime. Entity/DDL correspondence checked by eye against the design.

## 2026-12-09 · M1.8 — `sync-telegram` planning core, `engine-embed`, `engine-speech`, `app`

- `SyncPlanner`: pure state machine — recent slice (200 msgs) for the most active chat first, then
  deep backfill page by page, FLOOD_WAIT respected account-wide, per-chat error circuit breaker,
  capped backoff. Testable without TDLib, an account or a network.
- `HashEmbedder` (deterministic, for wiring/tests only — **not** semantic) and `OnnxEmbedder`
  (throws; S-05). `AsrEngine`/`VadEngine`/`Diarizer` ports + `UnavailableAsrEngine` that fails
  loudly instead of returning an empty transcript.
- `app`: manifest with `minSdk 31`, `allowBackup=false`, D2D-transfer exclusions, **no INTERNET
  permission at all** (it arrives with `:sync-telegram` and its guard), Compose shell with a lock
  screen and a status screen that states "no model installed". Manual `AppGraph` (no Hilt).

**Verified:** 7 `SyncPlannerTest` tests written — **not executed**. Manifest/backup posture checked
by `scripts/check-invariants.sh` (executed, PASS).

## 2026-12-09 · M1.9 — Reproducible build + CI scaffolding

- `scripts/verify-toolchain.sh` — prints exactly which components are missing and never claims
  readiness it cannot prove (executed here: **7 components missing**).
- `scripts/fetch-native.sh` — clones llama.cpp and hnswlib at pinned commits into `native/`,
  writes `native/*.commit`.
- `scripts/build-speech-aar.sh` — reproduces the sherpa-onnx AAR build; stops before producing a
  half-built artefact.
- `scripts/check-invariants.sh` — architectural invariants (module wiring, minSdk, network
  posture, no WebView, no telemetry, backup rules, logging hygiene, test presence, native pinning).
- `scripts/check-docs.py` — link/required-file/milestone-status integrity.
- `scripts/gen-dep-inventory.py` — regenerates the coordinate inventory inside
  `docs/DEPENDENCIES.md`.
- `.github/workflows/ci.yml` — `invariants` (runs anywhere), `build` + `dependency-audit`
  (need a real runner; **never executed**).

**Verified:** `check-invariants.sh` PASS, `check-docs.py` PASS, `gen-dep-inventory.py` 28
coordinates. All three actually ran in this workspace.

---

## What is next (in order)

1. First compile on a machine with a toolchain; fix the compiler errors this log cannot prevent
   (KI-05 lists the ones we expect).
2. **S-01**: make `jni_bridge.cpp` token loop real against llama.cpp `5e01c72…`; measure load time,
   tok/s, RSS on the device.
3. **S-02**: Room 3 + SQLCipher open/migrate/FTS5 test on API 31.
4. M2 onwards per `docs/IMPLEMENTATION_ROADMAP.md`.

# IMPLEMENTATION_LOG

**Project:** Karin — local-first Android Personal AI
**Stage:** 3 — Implementation
**Branch:** `arena/6c01bef3-karin`
**Current milestone:** M1 (Android foundation) — **IN_PROGRESS**

This is an append-only engineering log: what was built, in what order, what was *verified*, and
what was **not**. It exists because the honest answer to "is it done?" cannot be reconstructed
from a diff.

> **Environment caveat.** This workspace has **no JDK, Gradle, Android SDK/NDK or Maven access**, so
> nothing is compiled here. From M1.10 onward the build runs on **GitHub Actions**; the entries
> below marked "CI" were produced by a real runner, and `TEST_RESULTS.md` carries the numbers.
> Anything not marked CI is still a design claim plus inspection.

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

## 2026-12-09 · M1.10 — First real build: CI as the compiler

The workspace cannot compile Kotlin, so the build moved to GitHub Actions (ubuntu-24.04, JDK 17,
Gradle 8.11.1, SDK 35). Because Actions log blobs (`blob.core.windows.net`) are unreachable from
here, the workflow posts compile errors and failing tests as a comment on issue #1 — that comment
*is* the compiler output this agent reads. Six iterations:

| Iteration | Failure | Fix |
|---|---|---|
| 1 | `e: KarinError.kt:30 Unresolved reference 'message'` | `message` was a plain constructor parameter, not a property |
| 2 | `ValidatedArgs` parse errors, `suspend` local `deny()`, cross-module smart cast, `CharArray.isNullOrEmpty`, `Tool { }` SAM | rewrote the accessors, made `deny()` suspend, local `val` for the nullable param, `passphrase == null || isEmpty()`, `object : Tool` |
| 3 | missing `:core-data-vector` dependency in `engine-embed` | added |
| 4 | `KarinError` not a `Throwable`, so `Result.failure(KarinError)` failed | `KarinError` now extends `Exception` |
| 5 | 2 failing tests: job idempotency, same-claim-different-date | idempotency key index; conflict check moved before merge |
| 6 | 2 failing agent tests: scope reason, circuit breaker | fixture used an unknown chat (now known-but-ungranted + a new unknown-id test); `NeedsGrant` now counts toward the breaker |

**Result (CI, from the test XML):** `91 test executions, 0 failed, 0 skipped` across 9 modules
(84 distinct tests — `engine-llm`'s 7 run for both debug and release variants). Debug APK assembles.

Also in this step: the version catalogue was rebuilt from published repository metadata (D-050) and
the dependency set cut down to what actually resolves (D-051: no Room/SQLCipher/Tink/WorkManager in
M1); native compilation became opt-in (`-Pkarin.native=true`, stub CMake); `INTERNET` was added with
`NetworkPolicy` as its guard (D-052, SF-12); one workflow replaced the untested `ci.yml`.

**Release pipeline:** every push builds `app-debug.apk` and publishes it to the rolling
`apk-latest` release with a SHA-256 in the notes (`karin-m1-<sha>-debug.apk`, 25.1 MB).

**Not done in this step:** the native library (KI-04), any device install (TR-20), storage (KI-02).

## 2026-12-09 · M1.11 — Release pipeline, and the native seam

- Every push now builds the debug APK and publishes it to the rolling `apk-latest` release, with
  the commit SHA and APK SHA-256 in the notes, and deletes the previous asset so there is exactly
  one download.
- Compile diagnostics are posted into issue #1 (Actions log blobs are unreachable from this
  workspace), which is how the six compile/test fixes in M1.10 were found without local tooling.
- **Native seam:** `-Pkarin.native=true` builds `libkarin_llm.so` (306 KB stripped, arm64-v8a) and
  the APK packaging of it is verified. Two real defects were found by doing it: AGP wanted NDK
  `27.0.12077973` (now pinned), and the CMake `LLAMA_DIR` had one `..` too many — so every earlier
  "native build" had silently been the stub.
- **Not achieved:** compiling against the pinned llama.cpp. Three attempts, all killed by Maven
  Central `429 Too Many Requests` during plugin resolution (KI-16). The native steps now live in
  the build job and can no longer block the release.

Open for the next session: S-01 against a machine with a warm Gradle cache, then a device run.

## 2026-12-09 · M1.12 — The app becomes usable: chat, model import, memory cards

Trigger: the user's verdict was blunt and correct — the M1 shell had nothing to use. Also the
instruction to study tested projects first, "especially mycelia", which produced
`research/STAGE3_SIMILAR_APPS.md` and `ATTRIBUTIONS.md` (six projects, four licences, an explicit
copy/nothing-copied table).

Built:

- **Real inference.** `jni_bridge.cpp` now loads a GGUF, tokenizes, prefills, samples through a
  sampler chain (top-k → top-p → temp → dist, optional GBNF grammar), streams tokens, honours
  cancellation, and holds back partial UTF-8 so Persian is not corrupted mid-code-point. Written
  against the pinned `llama.h`, which was fetched and read for exact signatures (`llama_model_load_from_file`,
  `llama_init_from_model`, `llama_token_to_piece(…, lstrip, special)`, `llama_vocab_is_eog`).
- **Chat UI**: model picker, GGUF import from storage with progress, streaming reply, Stop, per-reply
  token count and tok/s, new conversation, conversations persisted encrypted.
- **Memory UI**: typed cards (note/fact/person/decision/idea), Persian-aware keyword search, "pin to
  prompt" with a visible core budget. This works with **no model at all** — deliberately.
- **Encrypted persistence**: AES-256-GCM JSON documents (D-053), atomic writes, corrupt document
  falls back to the empty state instead of crashing.
- **Status tab** reads the engine, the store sizes and the ABI rather than printing constants.

Not verified: none of this has run on a device, and the native path has not yet compiled against
llama.cpp in this environment (429 blocking, KI-16) — the CI step now builds it, offline-first,
before assembling the APK.

### M1.13 — The compile gate, cleared (2026-12-09)

Written in M1.12 is now *compiled*: all Kotlin modules, the Compose UI and a **real** llama.cpp
engine. Executed evidence, run `48491679820` on `caf4a96`:

| Step | Outcome |
|---|---|
| Structural invariants | PASS |
| 91 JVM unit tests | PASS |
| CMake + Clang against the pinned llama.h (NDK 27) | PASS |
| Link + package | `libllama.so` 12.8 MB, `libggml.so` 204 KB, `libggml-base` 1.8 MB, `libggml-cpu` 1.9 MB, `libomp` 961 KB, `libkarin_llm.so` 46 KB — all **inside** `app-debug.apk` |
| APK | `karin-m1-caf4a96-debug.apk`, 43,144,308 B, published to `apk-latest` |

Four defects were found only because the build finally ran, and each was fixed rather than papered over:

1. `Turn` was referenced unqualified in `PromptComposer` — the module did not compile at all.
2. `Modifier.weight` was imported from `androidx.compose.foundation.layout` (an internal symbol);
   it is a scope member and needs no import.
3. `llama_model_params.use_mmap` no longer exists at the pinned commit — replaced with
   `load_mode = LLAMA_LOAD_MODE_MMAP`.
4. The workflow asserted on a CMake `STATUS` line that Gradle never forwards; it now asserts on
   `libllama.so` being produced, which is what "the real engine was built" actually means.

Two infrastructure gaps closed on the way: build logs are published to a `ci-logs` branch (Actions
log blobs are unreachable from this environment, so a failing step used to be a dead end), and the
native step now tries offline first and falls back online when an uncached artefact blocks
configuration.

**Still not executed:** inference. Nothing has loaded a GGUF; TR-41/TR-42 remain BLOCKED (KI-04).

### M1.14 — Bilingual retrieval, and the life-log written down (2026-12-09)

The stated goal is "something like Mycelia, on a phone", with speech and messenger text in Persian, English
and the mix of both. That changed two things and confirmed one:

- **`core-common/…/Bilingual.kt`** (new, unit-tested): script counting → `PERSIAN` / `LATIN` / `MIXED` /
  `EMPTY`; a mixed sentence gets **no** single language tag instead of a guessed one (D-062); one tokenizer
  that folds Persian letters, Arabic-Indic digits, ZWNJ, Latin case and punctuation, shared by queries and
  documents.
- **Retrieval now uses it** in both places it exists: `FtsQueryBuilder.toMatchExpression` and
  `CardStore.search`. `"NDA، قرارداد"` becomes `"nda"* AND "قرارداد"*` — the previous splitter kept the
  Persian comma inside the term.
- **The assistant is told to mirror the user's language**, including a deliberate mix, instead of being told
  to "answer in the language the user writes in" and left to interpret it.
- **`docs/LIFELOG_MODEL.md`** (new): Mycelia's spine — boundary reasons, four timeline levels, per-stage
  retry — without continuous recording; sources ordered manual → mic → Telegram → share-sheet import;
  budgets for a 12 GB phone. D-063 (multilingual ASR only), D-064 (Mycelia spine), D-065 (no messenger
  scraping) record the choices.

Verified: `BilingualTest` (7 cases) and two new `FtsQueryBuilder` cases compile and run in CI; the whole app
stills builds and republishes the APK. Not verified: none of this has seen real speech — TR-46 stays BLOCKED
until an ASR exists.

### M1.15 — Always-on capture: the microphone, the VAD, the spool (2026-12-09)

The owner asked for 24/7 listening with batched processing and allowed the permissions needed for it.
Built and compiled:

| Piece | File | What is real about it |
|---|---|---|
| Energy VAD, adaptive floor | `engine-speech/…/EnergyVad.kt` | 30 ms frames, hangover, min/max segment length, four boundary reasons; **4 unit tests** with synthetic frames |
| Encrypted segment spool | `app/…/capture/SegmentSpool.kt` | AES-GCM per segment, id bound as AAD, retention purge, per-segment language field for D-062 |
| Microphone loop | `app/…/capture/PcmCapture.kt` | `AudioRecord` 16 kHz mono, VOICE_RECOGNITION source, writes only speech, flushes a half-sentence on stop as `MANUAL_STOP` |
| Foreground service | `app/…/capture/CaptureService.kt` | `microphone` FGS type, non-dismissible indicator with a Stop action, no boot receiver, explicit permission check |
| Record tab | `app/…/ui/CaptureScreen.kt` | live dBFS meter, room floor, segments with duration/reason/size, retention button, permission and battery-exemption flows |

Manifest gained `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`,
`POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and a non-exported service. No new
dependency; the VAD is arithmetic, not a model.

Not verified: none of this has run on a phone. `AudioRecord` source support, Huawei's power manager and
the real noise floor of a room are device facts (TR-47, KI-22). Transcription still does not exist, and
the tab says so instead of offering a dead button.

### M1.16 — Processing engine and real Telegram transport (2026-12-09)

Two halves, both compiled, one of them verifiable here.

**Processing.** `core-pipeline/JobRunner`: claims one job at a time under a lease, runs the stage
handler, retries with exponential backoff up to a limit, and fails a stage that has **no handler**
immediately with `NO_HANDLER` instead of retrying forever. `recover()` reschedules rows left RUNNING by
a dead process. Four unit tests cover completion, retry-then-terminal-failure, missing handler, and
drain counting. This is the executor the transcription stage plugs into; the ASR model itself is still
absent, and the queue will say `NO_HANDLER` rather than pretend.

**Telegram.** Real TDLib, three layers:
- `sync-telegram/TelegramAuth` — the authorization handshake as a reducer over TDLib's state updates.
  A wrong code keeps the step at `NEED_CODE` with the error attached; only `READY` clears it.
- `sync-telegram/TdRequests` + `TelegramMapping` — request builders and payload mappers, so a TDLib
  upgrade that renames a field fails a test instead of silently producing empty messages.
- `app/telegram` — `td_json_jni.cpp` (UTF-8 bytes across JNI, not modified-UTF-8 strings), `TdClient`
  (one receive loop, `@extra` correlation, suspend `send`), `TelegramStore` (encrypted messages, chats,
  credentials), `TelegramEngine` (handshake, recent sync), and a Telegram tab that asks for the API
  pair, the phone number, the code and the 2FA password.

CI: `tdlib.yml` builds the native library and publishes it; `build.yml` restores it and otherwise
builds the stub. **The TDLib build itself has not succeeded yet** (KI-24): the OpenSSL cross-build step
fails, and the log channel for that workflow is still being fixed.

### M1.17 — The build loop was the bottleneck, not the code (2026-12-10)

Every push ran NDK install → llama.cpp → 250+ Gradle tasks → tests → APK, so a single wrong import cost
a quarter of an hour; run `48520232331` took 20 minutes and still ended in a compile error. Split into
`check.yml` (invariants, docs, `gradle test`, `:app:compileDebugKotlin`, `-Pkarin.native=false`, no NDK,
no APK) and `build.yml` (APK only with `[apk]` in the message or a manual dispatch, no duplicated tests,
`native/llama` cached). `app`'s CMake/`ndkVersion` are gated like `engine-llm` already was.

Measured: 20 min → **88 s warm / 4 min cold** for the check (run `48530063447` passed with all module
tests and the app compiled).

## M1.18 — Speech becomes text, and the model gets something to answer from

| Slice | What was added | Evidence |
|---|---|---|
| ASR native | `engine-speech/src/main/cpp/whisper_jni.cpp` + CMake; whisper.cpp pinned in `scripts/fetch-native.sh` (v1.9.6). Stub build when the source tree is absent, exactly like llama.cpp. | `check.yml` compiles the Kotlin side; the native side is built only with `[apk]` (KI-28). |
| ASR port | `WhisperAsrEngine : AsrEngine` — loads once per session, feeds float PCM, parses UTF-8 JSON segments, refuses wrong sample rate or sub-250 ms clips. | Compile job; unit-testable parser. |
| ASR queue | `TranscriptionQueue` on `JobRunner`, `TranscriptStore` (encrypted), `SegmentSpool.markTranscribed` (text + PCM deletion in one write). | Record tab shows pending/done counters. |
| Models | `ModelEntry.kind` (LLM/ASR), `.en` whisper refused, profile derived from the file name. | Import path. |
| Context | `SessionRetriever` over cards/transcripts/Telegram (D-073), fed through `ContextAssembler` into every chat prompt. | `ChatEngine` requires a retriever, so an ignored corpus cannot compile. |
| Telegram | `sync()` driven by `SyncPlanner` (recent → backfill, flood-wait), live `updateNewMessage` stored immediately. | KI-24 still blocks a real run: no `libtdjson.so` yet. |

## M1.19 — TDLib built for real; the JNI can no longer rot silently

| Slice | What was added | Evidence |
|---|---|---|
| TDLib | `.github/workflows/tdlib.yml` now produces `libtdjson.so` (v1.8.71, NDK 27, API 31, static OpenSSL 3.0.15). Four separate causes fixed: invented OpenSSL `no-*` options, a non-existent NDK path, CMP0057 in the toolchain scope, and host-side source generation. | Run `48541626010` success; release asset `tdlib-arm64.tar.gz` 11,975,365 B; log shows `[611/611] Linking CXX shared library libtdjson.so`. |
| Packaging | `build.yml` restores the prebuilt, links it in CMake **and** copies it into `jniLibs` explicitly, so presence in the APK does not depend on AGP's imported-target behaviour. | Code + cache-keyed download step. |
| JNI guard | `scripts/check-jni.sh` compiles both bridges against the pinned upstream headers in four configurations, as a job in `check.yml`. | CI job "JNI compiles against pinned headers": success; local run: 4/4 ok, no warnings (D-075). |
| Sync | `TelegramEngine.sync()` drives `SyncPlanner` (recent slice → backfill, `FLOOD_WAIT_N` parsed into a wait), stores live `updateNewMessage`, and runs one initial sync on `authorizationStateReady`. | Compile job; runtime still needs a device (KI-24 notes). |
| Retention | Untranscribed audio kept 7 days; an expired segment keeps its record with `audioExpired`, and `pendingTranscription` ignores it. | Structural invariants; Record tab text. |

## M1.20 — Semantic search, scheduled transcription, and a signed release path

| Slice | What was added | Evidence |
|---|---|---|
| Embedding native | `engine-llm/src/main/cpp/embed_bridge.cpp` (+ source added to the module's CMake): loads a GGUF embedding model, `llama_encode` with mean pooling, L2-normalised output. | `scripts/check-jni.sh` — 6/6 configurations compile against the pinned llama.cpp headers. |
| Embedding Kotlin | `NativeEmbedder` behind the existing `Embedder` port; `SemanticIndex` + `EmbeddingStore` (encrypted vectors); `SessionRetriever` blends cosine below exact-term score. | Compile job; all retrieval paths are suspend and null-safe without a model. |
| Model kinds | `ModelKind.EMBED`, `ModelManager.promoteToEmbed`, `activeEmbed()`; Status tab can mark a file as the search model and index existing speech. | Compile job; UI text states that a chat model cannot be used for search. |
| Scheduling | `TranscriptionWorker` (periodic 6 h, battery-not-low, unique) + one-off run when capture stops; also refreshes the semantic index. | Compile job; dependency `androidx.work:work-runtime-ktx:2.9.1`. |
| Signing | `SIGNING_KEY` accepted as PKCS#12 base64, JSON blob (keystore + passwords) or properties; `assembleRelease` added to the APK job; `apksigner verify` report published to `ci-logs`. | Workflow validated; report appears as `signing-report.txt`. |

## M1.21 — What the published APK actually contains (run 48554563514, `0370e6a`)

| Library in `lib/arm64-v8a/` | Size | Meaning |
|---|---|---|
| `libkarin_whisper.so` | 5,391,448 | whisper.cpp JNI bridge — speech recognition is real in the APK |
| `libkarin_tdjson.so` | 317,192 | TDLib JNI bridge, linked against the prebuilt (was 4,528 B, the stub) |
| `libtdjson.so` | 32,416,864 | TDLib v1.8.71 itself |
| `libllama.so` + `libggml*.so` + `libomp.so` | 12,799,080 + 2,065,880 + 961,440 | llama.cpp chat engine |
| `libkarin_llm.so` | 50,216 | chat JNI bridge (now also hosts the embedding bridge) |

The build asserts each of these sizes, so a stub cannot ship silently (KI-28, KI-31). What is **not**
yet true: the release APK is unsigned (KI-32) — the debug APK is installable today, the release one must
not be installed until the secret holds the real keystore.

## M1.22 — Telegram became browsable; models became visible

| Slice | What changed | Evidence |
|---|---|---|
| Chat list | `TelegramEngine.refreshChatList()` stores titles/kinds via `getChat`, no messages; `TelegramStore.saveChats` merges them with cached counts. | `check.yml` green (`48576946165`). |
| Selection | `TelegramStore.selectedChats()` + `setSelected`; the list has checkboxes and "Sync chosen"; `SessionRetriever` returns no Telegram hits at all when nothing is selected (D-080). | Compile + unit tests. |
| Chat view | Open a chat, filter inside it, "Fetch newest" / "Load older" call `getChatHistory` for that chat only, with `FLOOD_WAIT_N` honoured. | Compile + unit tests. |
| Models tab | `ModelsScreen` + `ModelsController` + `ModelDownloader`: three kinds, import or https download, active file per kind, kind overridable (D-081). | Compile + unit tests; runtime needs a device. |
| Tabs | Chat · Memory · Record · Telegram · Models · Status, with Memory linking to Models when there is no speech yet. | UI code review. |

## M1.23 — Speech correctness, heat, and the Telegram session

| Slice | What changed | Evidence |
|---|---|---|
| Windows | `SegmentCoalescer` merges adjacent segments to ≥3 s (≤25 s, never across >1.5 s silence or a sample-rate change); `TranscriptRecord.segmentIds` records what a transcript covers. | `check.yml` green (`48586265890`). |
| Settings | `TranscriptionSettings` (encrypted): auto on/off, language auto/fa/en, initial prompt, min/max window, 2 threads. | Record tab switch + language buttons. |
| Heat | Mutex so only one pass runs; 30 s loop, 20 s cool-down, 2 windows per pass; worker does 3. | Code; a hotter/longer run needs a device. |
| Telegram session | Auto-reconnect from stored credentials, `close()` on dispose (keeps login), `restart()` escape hatch, connection state surfaced. | Compile + unit tests; device still needed for the real handshake. |
| Clarity | "What is happening" cards in both tabs; counters are Compose state and reset per pass. | UI code. |

## M1.24 — The signed APK that the assertions were hiding

| Slice | What changed | Evidence |
|---|---|---|
| Build red for the wrong reason | The release-APK assertion used `${rel_size path:-0}`, which bash rejects as a *bad substitution*. The step failed even though both APKs were complete, so run `48586886903` went red after a green build. The size is now read into a variable, and `apk-libs-release.txt` is published to `ci-logs` so a real stub can be told apart from a broken script. | Run `48588603394` **success**. |
| Signed release | `karin-m1-9bbcbc4-release.apk`, 46,048,478 bytes, V3 signer `CN="Karin Personal, O=Karin, C=IR"`, SHA-256 `39371969758d…b96a` — the same key as `karin-m1-f9f2257-release.apk`, so it installs over the old one. | `signing-report.txt` on `ci-logs`; release assets `karin-m1-9bbcbc4-release.apk` and `-debug.apk`. |
| Release natives | whisper 2,695,352 B, tdjson 268,264 B + 32,416,864 B, llama 5,071,024 B, all inside the release APK. | `apk-libs-release.txt`. |

## M1.25 — A button instead of a loop, and a visible model load

| Slice | What changed | Evidence |
|---|---|---|
| Heat | The capture service no longer runs whisper; the 30 s loop and its cool-down are gone with it. | Code removal in `CaptureService`. |
| Button | `Transcribe now` reads `MANUAL_WINDOWS` (2) and stops; the hourly `TranscriptionWorker` reads `WORKER_WINDOWS` (1) with `BatteryNotLow`, scheduled `UPDATE`. | Compile + unit tests. |
| Load visibility | `Progress` gained phase/model/loadMs/freeHeap/loadFailures/error; Record tab, Models tab and the new "Test model load" button print them. | Compile. |
| Fail-fast | A failed load backs off 5 min → 15 min → 1 h and stops after three until the owner asks. | Compile. |
| Memory explain itself | The Memory tab says how many segments are waiting and why they have no text; `StoreHealth` lists documents that failed to decrypt. | Compile. |
| Telegram | Process-scoped client (`TelegramHost`), graceful `TdClient.shutdown()` waiting for `authorizationStateClosed`, no shutdown on screen disposal, stored chats visible before `READY`, diagnostics in the card. | Compile + unit tests. |
| Manifest | `largeHeap="true"` so a large whisper model has room to open. | Manifest review. |
| Build | Check `48623429761` green (one compile error on `TdClient.shutdown` fixed first), then `[apk]` run `48624337260` green: `karin-m1-7432d79-release.apk`, 46,064,886 B, V3 `CN="Karin Personal, O=Karin, C=IR"`. | release assets + `signing-report.txt`. |

## M1.26 — The controls moved where they can be found

| Slice | What changed | Evidence |
|---|---|---|
| Record tab | `LazyColumn` instead of a clipped `Column`; "Speech → text" is the first card with the pending count and a live elapsed clock. | Compile + unit tests. |
| Labels | "opening" vs "converting" said separately; the primary button's text is its state. | UI code. |
| Models tab | "Open speech model (test only)" renamed, plus "Transcribe one window now (N waiting)" and the waiting count. | Compile. |
| Lifetime | Manual passes run on `AppSession.workScope`, so a tab switch cannot cancel them. | Compile. |

## M1.27 — The diagnostic log

| Slice | What changed | Evidence |
|---|---|---|
| `DiagnosticLog` | Bounded (2 MB, one rotation) plain-text log under `files/karin/logs/`, `INFO`/`ERROR` lines with `key=value` context, no secrets, no content. | Compile + unit tests. |
| Wired areas | `APP`, `SESSION`, `MODEL`, `SPEECH`, `CAPTURE`, `TELEGRAM`, `STORE`, `CHAT`, `SNAPSHOT`. | Compile. |
| Reading it | Status tab: path, size, last 30 lines, Copy / Save to Downloads / Refresh / Clear. Record and Telegram: "write these numbers to the log". | UI code; device needed for the clipboard and MediaStore paths. |

## M1.28 — Unblocking the APK job from Maven Central's 429

| Slice | What changed | Evidence |
|---|---|---|
| Mirror | `settings.gradle.kts` tries `maven-central.storage-download.googleapis.com` (Google's official mirror of Central) before repo1, for both plugins and dependencies. | `check.yml` green on the commit that compiled against it. |
| Guard | `scripts/prefer-central-mirror.sh` probes one known artefact; if the mirror does not answer, it deletes the mirror lines so the build behaves exactly as before. Called from both workflows. | Script review + `bash -n`. |
| Verification | `check.yml` `48646656103` green with the mirror in `settings.gradle.kts`; `[apk]` run `48647477403` green: `karin-m1-ffb94e3-release.apk`, 46,081,270 B, V3 `CN="Karin Personal, O=Karin, C=IR"`, SHA-256 `39371969758d…b96a`. | release assets + `signing-report.txt`. |
| Consequence | Runs `48641744055` and `48644217038` failed on `groovy:3.0.21` (429), not on the code: the APK job reported "Assemble debug APK = success" only because that step is `continue-on-error`, and the real failure is the "Fail if tests or APK failed" step. | `apk.log` on `ci-logs`. |

## M1.29 — The audio that used to disappear

| Slice | What changed | Evidence |
|---|---|---|
| No silent drops | `coalesce()` reports unreadable ids; the queue parks them and counts them. Windows shorter than 0.5 s are padded with silence instead of being refused. | Unit tests + compile. |
| Three strikes | Every window that ends without text gives its segments a strike; at 3 they are parked, excluded from the pending count, and shown with a retry button. | Compile. |
| Faster, cooler | 12 s windows (was 25) on 4 threads (was 2), plus a Fast/Careful switch that says what it changes. | Compile. |
| Verification | `check.yml` `48737368013` green; `[apk]` run `48737974068` green: `karin-m1-a432ab7-release.apk`, 46,097,654 B, V3 `CN="Karin Personal, O=Karin, C=IR"`. | release assets + `signing-report.txt`. |

## M1.30 — Stop, resume, and a receipt

| Slice | What changed | Evidence |
|---|---|---|
| Stop/resume | `TranscriptionQueue.requestStop()` (checked between windows), resume via the same button once stopped; the UI says "Stop after this window" and "stopping…" until it is true. | Compile. |
| States | working / done / stopped / failed / idle, plus `window N of M` and elapsed seconds. | Compile. |
| Receipt | `TranscriptionRun` persisted per pass, shown as "Last run … converted … failed … parked … duration". | Compile. |
| Per-segment status | converted / waiting / waiting after a failed try / parked / audio expired, on every row. | Compile. |

## M1.31 — Applying the ASR fixes (rate, encoder context, clocks)

| Slice | What changed | Evidence |
|---|---|---|
| Sample rate | `AudioRate.kt` added; `PcmCapture` follows `recorder.sampleRate`, resamples to 16 kHz, checks samples against timestamps, logs `requestedHz`/`deviceHz`. | `AudioRateTest` (4 tests) + compile. |
| Encoder | `whisper_jni.cpp` derives `audio_ctx` from the clip length. | `native-headers` job (JNI syntax check against pinned whisper headers). |
| Prompt | `initialPrompt` is empty by default; the bilingual default caused repeated sentences. | Compile. |
| Clocks | `recordedAtEpochMs` on segments and transcripts; retention and the Memory header use it. | Compile. |
| VAD | Absolute threshold −45 dBFS (was −38). | `EnergyVadTest` still green. |
| Provenance | The contributed report and its apply notes live in `docs/asr/` so the measurements are not lost. | Docs check. |

### M1.32 — the published APK is proved to be the built commit (2026-12-09)

Three release APKs from three different commits all came out at exactly 46,097,654 bytes (debug:
83,041,338 B). Sizes cannot distinguish a fresh build from a stale file, and the release asset is not
downloadable from the development sandbox, so the only available proof had to come from the build itself:
the `APK` job now greps `classes*.dex` inside the release APK for string literals that exist only in the
newest code (`deviceHz` from D-091, `stopping after the current window` from D-090, `recordedAtEpochMs`
from the clock fix), prints the APK's SHA-256 in the job summary, and fails the run if any marker is
missing. Run `48751233767` (commit `f43ae4e`) passed all three, so `karin-m1-f43ae4e-release.apk` is
provably built from D-090 + D-091 — the identical byte counts are alignment luck, not caching.

### M1.33 — server-side recognition, and the embedding-model crash (2026-12-09)

**App.** `speech/RemoteAsr.kt` (settings + OpenAI-compatible client + hand-written WAV writer),
`TranscriptionQueue` now drives an `AsrEngine` port with a remote path that needs no local model,
`CaptureController.applyServer/testServer`, a "Recognition server (recommended)" card in the Record tab,
`network_security_config.xml`, `NetworkPolicy.Purpose.SPEECH_SERVER`.

**Model safety.** `ModelManager.import` classifies GGUF by name (`guessKind`) instead of "not whisper ⇒ chat
model"; `setActiveLlm` returns `false` for a non-chat file and logs the refusal; `ChatController.send`
refuses again with a sentence; `reclassifyMislabeled()` runs at startup and repairs `bge-m3`-class entries
that older builds registered as chat models.

**Server.** `server/karin-asr/`: FastAPI gateway (`/health`, `/v1/audio/transcriptions`, `/`), faster-whisper
engine, conditioning chain (high-pass → spectral/DeepFilterNet → −20 dBFS normalisation), Persian text
cleaner, Docker image + compose (+ GPU override), `install.sh`, `selftest.sh`, `bench.sh`, Persian README.
`KARIN_ASR_DRY_RUN=1` starts the API with a fake engine so the contract is testable anywhere.

**Tests.** 20 pytest tests in `server/karin-asr/tests/` (auth, ready/loading, 16 k and 44.1 k uploads,
empty and garbage audio, plain-text format, Persian normalisation, duplicate-sentence removal, emphasis kept,
conditioning levels, silence not amplified). They caught one real defect before release: the
`X-Karin-Denoise` header contained a `→`, and non-latin-1 header values make Starlette fail the whole
response — the phone would have seen "server answered 500" for a working transcription.

**Not verified.** Nothing has run against `3.138.187.37`; this sandbox cannot reach it (see KI-46). No APK
was built from this commit yet.

### M1.34 — cloud chat model, and the repetition bug that was a flag (2026-12-09)

**Whisper.** `whisper_jni.cpp` sets `n_max_text_ctx = 0` (D-093). The first attempt used
`condition_on_previous_text`, which does not exist in the pinned v1.9.6 and was rejected by the CI JNI
compile — the field was removed there in favour of an internal rolling context that our own
`n_max_text_ctx = 16384` had switched on. Verified afterwards by compiling both JNI define paths against the
pinned `whisper.h`/`ggml*.h` locally. New
`app/speech/TranscriptCleaner.kt` removes adjacent duplicate segments/sentences and a repeated tail phrase,
normalises Arabic letters/digits to Persian, counts removals, and is wired into `TranscriptionQueue`
(`repeatsRemoved` in the `SPEECH window transcribed` log line). Nine JVM tests in
`app/src/test/.../TranscriptCleanerTest.kt`, including the owner's exact case (six copies → one).

**Cloud chat.** `app/chat/CloudChat.kt` (settings + `CloudChatStore` + `CloudLlmEngine` + `CloudHealth`),
`ChatEngine.streamCloud` + shared `buildRequest`, honest system prompt per engine, `ChatController.applyCloud
/testCloud/editCloud*`, and a "☁ use a cloud model" panel in the Chat tab (address, key, model alias, use
cloud / use this phone, test). `AppSession` wires the engine into `ChatEngine` as an optional port.

**Deliberate non-changes.** No default URL or key in the binary (public repository); no automatic fallback
from cloud to phone; the local engine, its model picker and its safety guard from D-092 are untouched.

**Not verified.** The cloud path has never been executed against the worker from a device — the request
shape follows the attached worker source, and the failure messages are written to be diagnosable from the
log if it disagrees.

### M1.35 — three-pass transcription, editable transcripts, warm chats (2026-12-09)

**JNI.** `whisper_jni.cpp` emits `logprob` and `nspeech` per segment (from `whisper_full_get_token_p` and
`whisper_full_get_segment_no_speech_prob`); compiled locally against the pinned v1.9.6 headers for both
`KARIN_WHISPER_REAL` values.

**Ports.** `TranscriptSegment` gained `logprob`/`noSpeechProb` with defaults (a remote engine that does not
send them still compiles and reads as "unknown", not as "bad").

**Speech.** `app/speech/SpeechScoring.kt` (pure): candidate scoring, trigram similarity, verdict with an
escape hatch to manual choice, `needsMorePasses`, `normalisePcm`. `TranscriptionQueue` runs the first pass,
escalates when unconvinced or when `thorough` is on, stores the winner plus the other decodes and the reason.
`TranscriptionSettings.thorough`, `CaptureController.setThorough`, a switch in the Record tab.

**Record.** `TranscriptRecord.alternatives` / `uncertainty`, `TranscriptStore.updateText` /
`chooseAlternative`, `CardsController.editTranscript` / `chooseTranscriptVariant`, `SemanticIndex.reembed`
(without an outer lock — reentrance would have deadlocked), and a `TranscriptRow` in Memory with an inline
editor, an "edited" badge and a list of the other decodes.

**Telegram.** `TelegramStore.warmChats`/`setWarm`, a second checkbox in the chat list, and
`SessionRetriever`: warm chats contribute their newest three messages always, a chat named in the question
contributes eight, both labelled in the context list.

**Tests.** 12 new JVM tests in `SpeechScoringTest` (confident hallucination loses, repetition counts, single
decode is never "uncertain", quiet audio lifted, silence untouched), on top of the 9 `TranscriptCleaner`
tests from D-093.

### M1.36 — the Telegram tab becomes a Telegram, with an assistant behind it (2026-12-09)

* **Mapping:** `TelegramMessage.outgoing` parsed from `is_outgoing`; `StoredTelegramMessage.outgoing` with a
  default so files written by earlier builds still open.
* **`TelegramContext`** (new, pure): `around()` (anchor ± 2, `me:`/`them:` lines), `recent()` (newest N for
  summaries and replies), `label()`, stable ids, and the three Persian questions the UI asks on the owner's
  behalf.
* **`ChatEngine`:** `stream`/`streamCloud`/`buildContext` accept `pinned: List<ContextHit>`; pinned blocks come
  first and are deduplicated by id.
* **`ChatController`:** `draft` (the input field moved out of `remember`), `askNow(question, pinned)`,
  `send(text, pinned)`, sources list shows pinned labels first.
* **`TelegramController`:** `MAX_MEMORY_CHATS = 5` with an explicit refusal sentence, `selectMode`,
  `listQuery`/`visibleChats`, `previews` (newest line per chat), `actionMessage`, `askAbout`, `summarise`,
  `draftReply`, `onAsk` callback.
* **`TelegramScreen`:** rewritten — sign-in pane, chat list with avatars and previews, conversation with bubbles
  and day separators, message action sheet, collapsible diagnostics.
* **`MainActivity`:** wires the one cross-tab call (`askNow` + switch to the chat tab).
* **Tests:** 8 `TelegramContextTest` cases (neighbour window, clamping, speaker labels, unknown anchor, stable
  ids, newest-lines-only, empty chat, label).

### M1.37 — voice prints, named speakers, and a tally that can be wrong (2026-12-09)

* **`VoiceFeatures`** (new, pure): 512-point radix-2 FFT, 26 mel filters, DCT-II → 13 cepstra, mean + spread,
  autocorrelation pitch, RMS loudness → 28-dim L2-normalised print; null for silence and for fragments.
* **`SpeakerBook`** (new): encrypted `speakers.json` of named profiles with running-mean centroids, cosine
  matching with a similarity floor and a margin, a `SpeakerTally` of guesses-vs-corrections, `forget`, `clear`.
* **`TranscriptRecord`:** `speaker`, `speakerAuto`, `speakerSimilarity`, `voice` (the print itself).
  `TranscriptStore.updateSpeaker`.
* **`TranscriptionQueue`:** computes the print from `window.pcm` before the audio is dropped, matches it when
  `autoSpeakers` is on, stores the guess and logs `SPEECH speaker suggested` with similarity and margin.
* **`TranscriptionSettings.autoSpeakers = true`** (free: no extra decode).
* **Memory:** every transcript shows `voice: …` (`not analysed` / `unknown — name it` / `Name (auto)`), with an
  inline editor, a "This is me" shortcut, and a header line reporting how often auto labels survived.
* **Tests:** 8 `VoiceFeaturesTest` cases (unit vector, silence refused, short fragment refused, same tone
  identical, different tones apart, noise tolerated, merge keeps unit length, unusable comparison is zero).

### M1.38 — the wire format, the sync storm, and the worker's tool half (2026-12-11)

* **`whisper_jni.cpp`:** emits line-and-tab instead of JSON; control characters in text become spaces;
  `append_escaped` deleted (unused, and its absence is the point).
* **`WhisperWire`** (new, engine-speech): `parse`/`parseLines`/`parseJson`, skipping malformed records,
  treating `nan`/`inf` as unknown, mapping centiseconds to milliseconds; `WhisperAsr.parse` delegates.
* **`WhisperWireTest`** (new, 8 cases): two-segment payload, Persian with punctuation, tab inside text, broken
  record, nan/inf, unknown language, legacy JSON, garbage.
* **Telegram:** `TdRequests.getChat`; `TelegramEngine.fetch` loads the chat before asking for history;
  `CHAT_NOT_FOUND` marks the chat finished and stops the retry loop; the login sync is capped at the twelve most
  recent chats (or the owner's selection).
* **Worker (`server/karin-worker.patched.js`, git-ignored):** tools/`tool_choice` forwarded, `tool` and
  assistant-`tool_calls` history preserved, `tool_calls` and `finish_reason` returned in the JSON reply.

### M1.39 — tools for the cloud model, with the owner's switch (2026-12-11)

* **`CloudChat.tools`** (consent), `CloudToolCall`, `CloudTurn`, `CloudLlmEngine.complete()` (non-streaming round
  that returns tool calls), `buildBody` with `tools`/`tool_choice` and appended tool turns.
* **`CloudTools`** (new): three JSON-schema tools, `parseArguments`, `clampLimit`, `bound`, and
  `CloudToolRunner` with a `TelegramReadPort` seam so it is testable without a phone.
* **`TelegramToolPort`** (new): title/id matching, stored-message reads, one bounded fetch when the chat was never
  opened.
* **`ChatController`**: `toolsAllowed`, `setToolsAllowed`, `answerWithTools` (≤3 rounds, then prose),
  `MAX_TOOL_ROUNDS`; the tool path bypasses streaming by design.
* **`ChatEngine`**: `cloudRequest` + `cloudComplete` so a tool round uses the same prompt construction as a
  streaming answer.
* **UI:** the switch and its consequence, in the cloud panel.
* **Worker:** tools/`tool_choice` forwarded, `tool` and assistant-`tool_calls` history preserved, `tool_calls`
  returned with `finish_reason`, and a tool-only final turn accepted; verified by extracting the functions and
  running them under `node`.
* **Tests:** 10 `CloudToolsTest` cases (schemas, argument parsing, clamps, bounded results, unknown tool, chat
  read with speaker labels, unknown chat, memory search, no-Telegram message).

### Fix note — an earlier claim corrected

D-099 claimed tool calling was "next" while the owner's request was treated as a preference to be argued with. It
was not a preference; it was a requirement I had mis-stated. The record is corrected here rather than silently
rewritten: the switch exists because he asked for one, not because the capability was ever forbidden.

### M1.40 — help, user info, filters, and paging (2026-12-11)

* **`CloudTools`** rebuilt around a `catalogue` of six `ToolDef`s: `karin_help`, `telegram_list_chats`,
  `telegram_user_info`, `telegram_read_chat`, `telegram_search_messages`, `memory_search`. Schemas, help text and
  dispatch all generated from the same list; `describeArgs` renders required/optional from the schema itself.
* **`read_chat`** gained `from` (`"me"` or a numeric sender id) and `before` (cursor), trims dropped lines from
  the old end, and returns a `before=<oldest id>` hint whenever more exist.
* **`TelegramReadPort`** (interface) now exposes `chats`, `stored`, `page(chatId, limit, beforeId, fromSelf,
  fromSender, download)` and `search(query, chatId, limit)`; `TelegramToolPort` implements them over the
  encrypted store with one bounded download for a chat that was never opened.
* **The prompt states the tools up front** (`ChatEngine.systemPrompt(..., toolsNote = true)`, only on the tool
  path): one short sentence naming the five abilities plus "call `karin_help` if unsure", so the first round rarely
  needs the help call; the full schemas still come with the request.
* **D-080 is kept:** `TelegramToolPort` only exposes chats in the owner's selection — unless he has not selected
  any, in which case everything stored is reachable rather than nothing.
* **Tests:** 16 `CloudToolsTest` cases, including help-drift (every tool appears in help), single-tool help, a
  wrong tool name, `from:"me"`, paging with a real cursor, group sender counts, and search-with-no-hits.

### M1.41 — the audit patch, and what happened when it met CI (2026-12-11)

* Applied `karin-669ff7c-repair.patch` (26 files). It compiles — the first CI run reached the tests, which the
  bundle's author could not do.
* **VAD tests were built on DC.** Every "speech" frame in `EnergyVadTest` was a constant 6000, which the patch's
  new 85 Hz high-pass removes by design, so four tests failed against a detector that was working correctly.
  Rewritten around a 200 Hz tone (period 80 divides the 480-sample frame, so frames stay phase-continuous), and
  the "one frame opens a segment" case became "a click cannot become a long segment" — a loud transient makes the
  filter ring for a frame or two, which is exactly enough for two-frame onset, and a 60 ms segment is the honest
  outcome.
* **The end boundary was put back** to `lastVoice + one frame` (bounded by the current frame), so a segment no
  longer includes the hangover it waited for.
* `git apply --check` and `scripts/check-invariants.sh` were run before the commit; CI (`48976360926`) is green:
  compile, all module tests, JNI and structural invariants.

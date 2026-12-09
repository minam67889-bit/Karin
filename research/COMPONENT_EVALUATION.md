# COMPONENT EVALUATION — What to reuse, what to build, and where the seams are

**Companion to:** `PROJECT_LANDSCAPE.md`, `PROJECT_COMPARISON.md`, `SECURITY_AND_PRIVACY_REVIEW.md`, `OPEN_QUESTIONS.md`
**Snapshot:** 2026-12-09
**Scope note:** this document evaluates and specifies *interfaces and integration seams*. It deliberately contains **no product implementation**.

---

## 1. Executive evaluation

The product decomposes into three "hard native" problems and one "hard modelling" problem:

1. **Native runtime surface** — LLM + speech + ONNX + TDLib all arrive as `.so` files. That is four native dependency trees in one APK, each with its own ABI/NDK/CMake expectations.
2. **Encrypted data plane** — one SQLCipher database must own *everything* durable (messages, audio index, memory, vectors, agent audit log). Multiple databases = multiple keys = multiple failure modes.
3. **Long-running pipeline** — record → VAD → ASR → diarize → extract → embed → index, on a device that can kill the process at any moment.
4. **The modelling problem** — "people, events, decisions, relationships" must be extracted by a 1–4B model that is allowed to be wrong; the schema must tolerate being wrong (confidence, provenance, supersession) instead of assuming correctness.

**Net evaluation:** the *runtime* and *crypto* layers are commodity and should be bought (llama.cpp / sherpa-onnx / TDLib / SQLCipher / Tink — all permissive). The *domain* layers (memory schema, timeline, permissioned agent) have **no reusable open-source implementation that runs on Android**, and must be built. The boundary between "buy" and "build" is unusually clean in this problem space — which is the main good news of this survey.

---

## 2. Reuse ledger

For each component: what specifically to take, and what to deliberately leave.

### 2.1 `ggml-org/llama.cpp` — TAKE engine, JNI shape, GGUF metadata reader

| Take | Leave |
|---|---|
| `llama.cpp` core + `ggml` as a CMake subproject (as `examples/llama.android/lib` does) | `llama-server`, `llama-cli`, `common/` CLI plumbing, HTTP layer |
| JNI bridge pattern from `examples/llama.android/lib/src/main/cpp/ai_chat.cpp` (single facade, token `Flow` to Kotlin) | The demo's `minSdk 33` and its 2-ABI restriction — **unless** you accept them (see §3) |
| `GgufMetadataReader` idea: read model metadata (arch, quant, context length, tokenizer id) **before** loading, to drive model-management UX | Its sample UI |
| Chat-template + tool-call rendering from `common/chat.h` (native format handlers for Llama 3.x/Hermes/Qwen) | Grammar files for models you don't ship |
| GBNF / `llguidance` constrained decoding for tool-call JSON | — |

**Why take the JNI shape:** the verified demo already solves the two things people get wrong — keeping the `llama_context` off the UI thread and returning tokens as a Kotlin `Flow` with cancellation. **[V]**

### 2.2 `k2-fsa/sherpa-onnx` — TAKE the AAR wholesale

| Take | Leave |
|---|---|
| `sherpa_onnx` AAR (built from a pinned tag; release artefact `sherpa-onnx-v2.0.4-android.tar.bz2` + `android/SherpaOnnxAar`) **[V]** | The 17 demo apps (read them; don't ship them) |
| `SherpaOnnxVadAsr` pattern: streaming VAD gate + non-streaming ASR, with segment boundaries — exactly the "consented recording" pipeline **[V]** | Its bundled model-download UX |
| `SherpaOnnxSpeakerDiarization` + `SherpaOnnxSpeakerIdentification` patterns **[V]** | Laptop-scale clustering assumptions |
| `SherpaOnnxKws` (wake word) as an optional always-on trigger **[V]** | — |
| `SherpaOnnxForcedAlignment` for word-level timestamps on already-transcribed audio **[V]** | — |
| F-Droid reproducible-build recipe (`fdroid-reproducible-builds.md`) as the model for your own reproducible native builds **[V]** | — |

**Concentration risk:** one dependency now serves S2+S3+S4 (+ optional S12 wake word). Mitigation: expose `AsrEngine` / `VadEngine` / `Diarizer` interfaces so `whisper.cpp` + Silero-on-ORT remains a 1-day swap, and pin the AAR by hash.

### 2.3 `tdlib/td` — TAKE the library, BUILD it yourself

| Take | Leave |
|---|---|
| TDLib at a pinned commit; build via `example/android/{fetch-sdk.sh, build-openssl.sh, build-tdlib.sh}` in CI with Docker (`docker build --output tdlib .`) **[V]** | **Any community prebuilt TDLib AAR** (a 4–12★ repo shipping a native blob is an unacceptable trust boundary for a full message archive) |
| Official Java/JNI interface; wrap as Kotlin `Flow` over the `TdApi` update callback | Telegram-Android / Telegram-FOSS source (GPL-2.0) |
| TDLib's own local DB encryption key + `TDLib` database directory in app-private storage | TDLib's verbose logs in release builds (disable/compile-out) |
| History pagination + update stream as the sync primitive; **TDLib FTS** for raw message search as a pre-index | Media auto-download off by default |

**Build decisions to record:** OpenSSL version (1.1.1 default "much smaller binary footprint and better performance" **[V]** — but check the security-support date at build time), `JSON` vs `Java` interface (Java is the natural fit for a Kotlin app), ABI set, min API, whether to build `arm64-v8a` only for the first release.

### 2.4 `sqlcipher/sqlcipher-android` + `tink-crypto/tink-java` — TAKE (this layer is solved)

| Take | Leave |
|---|---|
| `net.zetetic:sqlcipher-android:4.21.0@aar` (Community edition, Maven Central) + `androidx.sqlite:sqlite` **[V]** | `androidx.security:security-crypto` (deprecated) |
| One database, one key, `SupportSQLiteOpenHelper`-level integration so Room **or** SQLDelight both work | Multiple encrypted DBs (TDLib's DB is the one unavoidable second store — see §5) |
| Tink streaming AEAD for audio blobs and any export files (key rotation for free) | Tink `KeysetHandle` stored unprotected — must be wrapped by Keystore |
| SQLCipher `PRAGMA cipher_migrate` path for schema/key upgrades | — |

### 2.5 `google-ai-edge/gallery` (Apache-2.0, Kotlin) — TAKE patterns, not code volume

| Take | Leave |
|---|---|
| Model-manager UX: list / download / verify / delete / quant choice per device RAM | Its "Agent Skills from a URL" mechanism (remote tool definitions = remote influence channel) |
| Chat state machine incl. streaming, cancel, retry, token accounting **[V]** | Its demo-only persistence (no memory, no encryption) |
| The demonstrated *composition*: chat + on-device ASR dictation + EmbeddingGemma-2 retrieval in one app **[V]** — proof that S1+S2+S8 fit together on-device | Telemetry/analytics defaults (must be removed, not disabled) |

### 2.6 `shubham0204/SmolChat-Android` (Apache-2.0, Kotlin) — TAKE as the readable reference

Small enough to read end-to-end; shows llama.cpp JNI + Compose + model import in a minimal, permissive codebase **[V]**. Best starting point for understanding the JNI↔Compose boundary before writing your own. Active (2026-12-03).

### 2.7 `snakers4/silero-vad` — TAKE the model file, not the Python package

`silero_vad.onnx` is in-repo under MIT **[V]**. Consume via sherpa-onnx (preferred, one runtime) or ORT Mobile. Ignore `silero_vad.jit` (PyTorch-only) and the Python packaging.

### 2.8 `nmslib/hnswlib` or `unum-cloud/USearch` — TAKE only if Spike-4 says so

Header-only C++ (hnswlib) or C++ with JNI bindings (USearch), both Apache-2.0 **[V]**. Requirements: build via NDK, persist (id → vector) pairs in SQLCipher, rebuild index at startup or maintain an append-only log + periodic compaction. **Never** keep the index as the source of truth.

### 2.9 Pattern-only sources (no code reuse)

| Source | Pattern to adopt | Why not code |
|---|---|---|
| `mycelia-tech/mycelia` **[V]** | Staged, resumable audio pipeline (VAD → ASR → conversation extraction → summarisation) with per-stage observable state; multi-resolution timeline (5 min / 1 h / 1 d / 1 w) | Deno/Mongo/Redis/GPU; server-only |
| `screenpipe/screenpipe` **[V]** | Capability-gated tool access enforced *outside* the model, deny-by-default, per-consumer tokens | Commercial licence, desktop-only |
| `microsoft/graphrag` | Entity + relationship extraction → community summaries → hierarchical answers | Python; LLM-cost-heavy ingestion |
| `mem0ai/mem0` **[V]** | ADD/UPDATE/DELETE memory operations with conflict resolution instead of blind append | Python/TS |
| `letta-ai/letta` | Core memory (always in prompt) vs archival memory (retrieved) separation | Server |
| `signalapp/Signal-Android` | Key lifecycle, `FLAG_SECURE`, backup exclusion, log hygiene | AGPL-3.0 |

---

## 3. Native dependency surface and ABI strategy

**Verified constraint that shapes everything:** the official llama.cpp Android example fails the build for any ABI other than `arm64-v8a` and `x86_64` (`CMakeLists.txt` → `FATAL_ERROR: Unsupported ABI`) **[V]**, and sets `minSdk = 33` **[V]**. TDLib can target a chosen ABI list and min API **[V]**. `sqlcipher-android` supports API 23+ on four ABIs **[V]**. sherpa-onnx ships four `jniLibs` directories **[V]**.

**Implication:** the *intersection* that is cheap to support today is `arm64-v8a` (+ `x86_64` for emulators), with `armeabi-v7a` deferred. Recommendation: **ship `arm64-v8a` + `x86_64`**, use ABI splits / App Bundle to keep per-device download sane, and treat 32-bit as a post-1.0 port (needs verifying llama.cpp's 32-bit ARM path, which the demo explicitly refuses).

**Binary-size budget (order-of-magnitude, to be measured):** llama.cpp (arm64, no GPU backends) + sherpa-onnx + ONNX Runtime + TDLib + SQLCipher is a **multi-tens-of-MB** native payload before any model. This argues for: ABI splits, `minifyEnabled true` from day one (the llama.cpp demo already does **[V]**), and treating on-device model packaging (`.gguf`, `.onnx`, `.task`) as **user-downloaded, hash-verified, never bundled** — otherwise the APK is model-sized.

**Native trust boundary:** four `.so` families from four upstreams = four supply chains. Controls: pin by commit/tag, build in your own CI where a build recipe exists (TDLib, sherpa-onnx both provide one), record hashes in the repo, and never consume a prebuilt native blob from an unvetted third party.

---

## 4. Module / seam map (evaluation-level, no implementation)

The point of this map is to define **seams that keep the risky choices reversible**. Each seam is an interface you can swap without touching UI or domain logic.

```
:app                      Compose UI, navigation, consent surfaces
:domain                   People, Events, Decisions, Relationships, Timeline,
                          MemoryItem (provenance + confidence + supersession)
:data-encrypted           SQLCipher store (Room or SQLDelight) + migrations
:data-vector              VectorStore interface → hnswlib | USearch | sqlite-vec | ObjectBox
:crypto                   Keystore + Tink AEAD + DB key lifecycle (+ biometric gate)
:inference-llm            LlmEngine interface → llama.cpp JNI | LiteRT-LM
:inference-speech         AsrEngine / VadEngine / Diarizer interfaces → sherpa-onnx
:inference-embed          Embedder interface → ONNX transformer | model2vec
:sync-telegram            TDLib wrapper (Flow of updates), sync cursor, backfill policy
:pipeline                 Job queue + stage state machine (record→VAD→ASR→diarize→extract→embed→index)
:agent                    Tool registry, argument validation, capability tokens, audit log, confirmations
```

**Seams that are genuinely load-bearing (must exist from day one):**

1. **`LlmEngine` ↔ everything else.** The bake-off (llama.cpp vs LiteRT-LM) must be a build-flavour decision, not a rewrite. Interface needs: `loadModel(descriptor)`, `stream(prompt, params)`, `applyTemplate(messages, tools)`, `tokenize/detokenize`, `contextUsage()`, `cancel()`.
2. **`VectorStore` ↔ memory.** Insert/delete/query-by-vector + metadata filters; the *source of truth is SQL*, so any index can be rebuilt. This single decision de-risks Spike-4 entirely.
3. **`AsrEngine` ↔ pipeline.** Because sherpa-onnx bundles ASR+VAD+diarization, the seam must be per-capability, not per-library, or swapping engines becomes a refactor.
4. **`ToolExecutor` ↔ agent.** Every tool call goes through: schema validation → capability check → confirmation policy → execution → audit row. The model is never the enforcement point.
5. **`KeyProvider` ↔ data-encrypted.** Unlock modes (passphrase / biometric / device-credential) must not leak into DAO code.

**Deliberately *not* seams:** the domain schema (people/events/decisions) — internal churn here is normal and abstraction would be premature.

---

## 5. Data-plane evaluation (the part that decides whether the product is honest)

The brief promises *fully encrypted local data*. That promise is only true if **every** durable artefact is covered. Enumerated stores:

| Store | Encryption | Owner | Notes |
|---|---|---|---|
| Primary DB (memory, timeline, messages, embeddings, audit) | SQLCipher AES-256 page-level, key from Keystore/Tink | us | Single DB. Vectors inside it (or in a side table) so they inherit page encryption |
| TDLib database | TDLib DB key (we supply), file-level encryption | TDLib | **Unevaluated in this survey [X]:** which cipher/mode TDLib uses for its local DB and whether the key can be rotated without full re-login. Must be resolved before claiming "fully encrypted". |
| Audio blobs (if retained) | Tink streaming AEAD, per-file keys | us | Policy question: retain raw audio or only features/transcript? Retention choice is a privacy decision (§`SECURITY_AND_PRIVACY_REVIEW.md`) |
| Model files (GGUF/ONNX) | **not** secret | us | Integrity-hashed, not encrypted (they're large, non-sensitive) — but note they *reveal* usage intent; acceptable |
| Logs / crash dumps | none | us | Must be disabled/stripped in release |
| Backups | Android auto-backup excludes DB + audio by rule | us | `android:allowBackup=false` or explicit exclusion rules **[D]** |
| Recents thumbnail / screenshots | platform | us | `FLAG_SECURE` on sensitive screens **[D]** |
| Keystore keys | hardware-backed where available | platform | Non-exportable; biometric-bound where used |

**Evaluation verdict:** the only genuine uncertainty in the crypto plane is **TDLib's own local-DB encryption semantics**, plus the general problem of *key loss* (uninstall, Keystore invalidation, factory reset). The latter has no library solution and must be a product decision (see `OPEN_QUESTIONS.md` #7).

---

## 6. Performance / hardware envelope (evaluation, not measurement)

No benchmarking was possible in this survey; treat the following as the **design envelope to be validated**, with the specific numbers marked unknown.

| Tier | Assumed device | Viable LLM (4-bit) | Speech | Feasibility |
|---|---|---|---|---|
| A | 12 GB RAM, 2024+ flagship (Snapdragon 8 Gen 3 / Tensor G4+) | 7–8B | streaming ASR + diarization concurrently | Plausible **[A]** |
| B | 8 GB, mid-range 2023+ | 3–4B | ASR ~real-time, diarization post-hoc | Plausible **[A]** |
| C | 6 GB, entry 2022+ | 1–2B | post-hoc ASR only | Tight; must be measured **[X]** |
| D | 4 GB / 32-bit | — | — | Out of scope for v1 |

**Non-obvious couplings to watch (all **[X]**, all in Spike-2):**
- LLM KV cache + ONNX ASR session + vector index resident simultaneously → peak RSS is the binding constraint, not any single model.
- Thermal throttling during 30-minute transcription + summarisation passes.
- `arm64` KleidiAI/i8mm paths help LLM prefill dramatically but do nothing for ONNX ASR.
- Model *swap* cost (chat model ↔ embedder) can dominate perceived latency if they can't be co-resident.

---

## 7. Build-vs-buy summary

| Capability | Buy (adopt) | Build | Why |
|---|---|---|---|
| LLM inference | llama.cpp | thin JNI + model manager | no one else's engine fits; the JNI is small |
| ASR/VAD/diarization | sherpa-onnx AAR | recording/consent UX + speaker enrolment UX | AAR exists, verified |
| Embeddings | ONNX runtime | embedder choice + batching/caching | commodity |
| Telegram | TDLib | sync layer, backfill policy, mapping to domain | library is protocol-only by design |
| Storage | SQLCipher + Room/SQLDelight | schema, migrations, key lifecycle | commodity |
| Crypto | Tink + Keystore | unlock UX, rotation, recovery policy | commodity |
| Vector index | hnswlib/USearch **or** ObjectBox | persistence + rebuild + hybrid fusion | no Android-native open vector DB is trustworthy enough to be the source of truth |
| Memory/domain model | — | **all of it** | nothing exists that runs on Android |
| Timeline UI | — | **all of it** | Mycelia's D3 model is a reference, not portable |
| Agent + permissions | — | **all of it** (constrained decoding is the only bought primitive) | cloud agent frameworks assume a trusted executor |
| Background pipeline | WorkManager/foreground service | job queue + stage machine | resumability is product-specific |

---

## 8. Top integration risks (ranked by product impact)

1. **Four native toolchains in one build.** Highest probability of week-losing friction. Mitigation: prove the *combined* build (llama.cpp + sherpa-onnx + TDLib + SQLCipher in one `:app`) in Spike-0, before feature work.
2. **TDLib local-DB encryption unverified.** Blocks an honest "fully encrypted" claim. Must be resolved early, because it changes the TDLib directory/key bootstrap design.
3. **Diarization quality on real phone audio.** Could invalidate "speaker identification" as a headline feature. Measure before promising.
4. **Memory extraction quality from a 1–4B model.** GraphRAG-grade extraction with a phone model may produce noisy people/events. Design must tolerate low precision (confidence, provenance, user correction UI) rather than assume high precision.
5. **"Always-on personal AI" vs Android background policy.** Product-shaping, not fixable in code.
6. **Telegram ToS/api_id.** Legal/product risk that no architecture removes.
7. **Model-weights licensing** (Gemma/Qwen/EmbeddingGemma/pyannote) unverified in this environment — a shipping blocker if the chosen default model turns out restrictive.

---

## 9. Evaluation of the three "reference apps" you may be tempted to fork

| Candidate | Fork cost | Fatal issue |
|---|---|---|
| `rikkahub` (AGPL-3.0, Kotlin, 9.5k★, active) **[V]** | Low — it's a real Kotlin Android AI app | **AGPL-3.0** ⇒ whole product becomes AGPL. Also multi-provider/cloud-centric, no on-device memory model. |
| `google-ai-edge/gallery` (Apache-2.0, Kotlin) **[V]** | Medium | It is a *showcase*: no persistence layer, no crypto, no domain model. You'd keep ~15 % of it. |
| `SmolChat-Android` (Apache-2.0, Kotlin, 933★) **[V]** | Low | Minimal by design; single-user, no memory, no crypto, no speech. Best *starting skeleton*, worst *feature base*. |

**Recommendation:** start from a clean Kotlin/Compose skeleton, copy *patterns* (not files) from Gallery for model management and from SmolChat for the JNI boundary, and read `rikkahub` only for UX ideas — with an AGPL firewall (no file from it ever enters the tree).

---

## 10. What would change this evaluation

- If Spike-1 shows LiteRT-LM is materially faster/better on GPU/NPU for the target device set, S1 flips — and with it the model format (`.litertlm` vs `.gguf`), the model-manager UX, and the grammar/tool plumbing. **This is the single most consequential unknown in the survey.**
- If Spike-4 shows `sqlite-vec` builds cleanly with NDK and is fast enough, S7 simplifies to "one database, one extension" and removes a whole index-maintenance subsystem.
- If Spike-3 shows diarization is unusable on phone audio, "speaker identification" should be repositioned as *enrolment-assisted attribution* (known voices only) rather than open-set diarization.
- If Telegram policy review blocks account automation, S5 shrinks to "user-initiated export/import", which changes the sync layer from daemon to one-shot job.

---

## 11. Sources

All repository facts: GitHub REST API, 2026-12-09 (see `research/data/repos.tsv` and the file-level citations in `PROJECT_LANDSCAPE.md` §10). Files inspected for this document: `examples/llama.android/lib/src/main/cpp/CMakeLists.txt` and `app/build.gradle.kts` (ABI `FATAL_ERROR`, `minSdk 33`, Java 17, `minifyEnabled`), `sherpa-onnx/android/{README.md,SherpaOnnxAar/README.md}`, `tdlib/td/example/android/README.md`, `sqlcipher-android/README.md`, `silero-vad/src/silero_vad/data/` (ONNX assets), `objectbox-java` root tree (bindings-only), `screenpipe/LICENSE.md`, `mycelia-tech/mycelia/{README.md,deno.json}`.

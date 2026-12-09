# PROJECT LANDSCAPE — Open-source building blocks for a local-first Android Personal AI

**Document status:** Stage 1 (Research, Discovery & Technical Evaluation)
**Snapshot date:** 2026-12-09 (all repository metadata fetched from the GitHub REST API on this date)
**Target product:** a fully independent, local-first Android "personal AI" (on-device LLM, long-term memory, semantic search, Telegram sync, consented audio capture + transcription + diarization, personal timeline/people/events, permission-controlled local agent, encrypted storage, no cloud AI).
**What this document is not:** a design, an implementation plan, or a decision record. It is a landscape survey plus an evidence-backed feasibility read. No application code is produced at this stage.

---

## 0. How to read the evidence tags

Every non-obvious claim in this document carries one of:

| Tag | Meaning |
|---|---|
| **[V]** Verified | Confirmed against repository content / GitHub API response during this survey. Quote or path given. |
| **[D]** Documentation-based | Stated by the project's own docs/README, not independently exercised. |
| **[A]** Assumption | Reasonable inference from architecture, **not** yet demonstrated. |
| **[X]** Unknown / unverified | Could not be checked in this environment; listed in `OPEN_QUESTIONS.md`. |

### 0.1 What was actually inspected

- GitHub REST API: repository metadata (stars, license, archived flag, last push, open issues, default branch), latest release, license endpoint, directory listings, and raw file content of `README`, `LICENSE`, build files, and Android demo projects. Raw dump: `research/data/repos.tsv`.
- Inspected source/build files include: `ggml-org/llama.cpp:docs/android.md`, `examples/llama.android/{app/build.gradle.kts,lib/src/main/cpp/CMakeLists.txt}`, `docs/function-calling.md`; `k2-fsa/sherpa-onnx:android/README.md`, `android/SherpaOnnxAar/README.md`; `tdlib/td:README.md`, `example/android/README.md`, `LICENSE_1_0.txt`; `google-ai-edge/LiteRT-LM:README.md`; `google-ai-edge/gallery:README.md`; `mycelia-tech/mycelia:README.md`, `deno.json`; `screenpipe/screenpipe:README.md`, `LICENSE.md`; `mem0ai/mem0:README.md`; `objectbox/objectbox-java:README.md` + root tree; `sqlcipher/sqlcipher-android:{README.md,LICENSE}`; `mybigday/llama.rn:README.md`; `kuzudb/kuzu:README.md`; `snakers4/silero-vad` model directory listing.

### 0.2 What could **not** be inspected (and therefore is not asserted)

- **Hugging Face is unreachable from this sandbox** (`huggingface.co` → no connection). Therefore: no model-level license verification for Gemma/Qwen/Whisper/pyannote/EmbeddingGemma weights, no access to HF model cards, no gated-model acceptance flows. Any statement about *model weights* licenses in this document is either **[D]** (quoted from a repo LICENSE file) or **[X]**.
- Vendor documentation sites (`k2-fsa.github.io`, `docs.objectbox.io`, `developer.android.com`, `ai.google.dev`) were not fetched; Android platform claims are **[D]/[A]** based on repo files and stable platform knowledge, and are flagged for confirmation during prototyping.
- No device was available. **No performance, thermal, battery, or memory measurement in this survey is empirical.** All figures are either project-published **[D]** or categorised as unknowns.

> Consequence: the honest output of Stage 1 is *"these are the credible candidates and here is what must be measured or prototyped before committing"*, not *"these components will work"*.

### 0.3 A metadata anomaly worth recording

`microsoft/onnxruntime` returned `stargazers_count: 83` (created 2018-11-10, `fork: false`, `html_url` correct, license MIT). The star count is implausible for that project and is almost certainly an API/data artifact in this environment. Star counts elsewhere in this document are used only as a rough adoption signal and are never used as a technical argument.

---

## 1. Subsystem decomposition used throughout

The product brief maps onto twelve technical seams. This decomposition is used consistently across all five research documents.

| ID | Subsystem | What it must do | Hard constraints from the brief |
|---|---|---|---|
| **S1** | LLM inference runtime | Run an instruct LLM on-device, streaming tokens, tool-call capable | Fully offline, no network |
| **S2** | ASR (speech → text) | Transcribe recorded audio locally, with timestamps | Offline, multiple languages, background-safe |
| **S3** | VAD | Detect speech segments; gate recording/transcription | Cheap, always-on-capable |
| **S4** | Speaker ID / diarization | "Who spoke when", enrol known voices | Offline, privacy-critical (voiceprints are biometric) |
| **S5** | Telegram integration | Auth, sync history, incremental message ingestion | TDLib-level client, ToS-compliant |
| **S6** | Personal memory & knowledge model | People, events, decisions, relationships, timeline | Local schema ownership, long-horizon edits |
| **S7** | Retrieval (vector + lexical + graph) | Semantic search, hybrid retrieval, rerank | On-device, incremental indexing |
| **S8** | Embeddings | Turn text into vectors locally | Offline, small enough for mobile |
| **S9** | Agent & tool calling | Constrained, permission-gated actions | No unauthorised side effects |
| **S10** | Encrypted storage | Encryption at rest, key management, migrations | Key never leaves device |
| **S11** | Background execution | Long transcription, sync, indexing under Android lifecycle | Survives process death, respects Doze |
| **S12** | App shell / reference UX | Compose UI, model management, consent surfaces | Android-native |

---

## 2. S1 — Android local LLM runtimes & GGUF inference

### 2.1 `ggml-org/llama.cpp` — the de-facto on-device inference engine

- **Repo / docs:** https://github.com/ggml-org/llama.cpp · Android guide: `docs/android.md` · API surface: `include/llama.h`
- **License:** MIT **[V]** (`license.spdx_id: MIT`)
- **Language / architecture:** C/C++17 core (ggml tensor library + backends), per-language bindings; C API, plus `common/` helpers (`chat.h`) and `llama-server`.
- **Maintenance:** Extremely active. Last push 2026-12-09T17:13Z, latest release `v1.1.1` (2026-12-04), 138,380 stars, 2,963 open issues/PRs **[V]**. (The `v1.1.x` versioning is new relative to the historical `b####` build tags — a release-pinning detail to watch.)
- **Android compatibility — verified, not assumed:**
  - `examples/llama.android` exists with `app/`, `lib/`, Gradle KTS + CMake **[V]**.
  - `docs/android.md` **[V]** states the Android binding "supports hardware acceleration up to `SME2` for **Arm** and `AMX` for **x86-64** CPUs", auto-detects hardware, exposes `GgufMetadataReader`, an `InferenceEngine` via an `AiChat` facade, and returns tokens as a Kotlin `Flow`.
  - `examples/llama.android/app/build.gradle.kts` sets `compileSdk = 36`, **`minSdk = 33`**, Java 17 **[V]**.
  - `.../lib/src/main/cpp/CMakeLists.txt` **aborts on any ABI other than `arm64-v8a` and `x86_64`** (`FATAL_ERROR: Unsupported ABI`), enables `GGML_CPU_KLEIDIAI` + `GGML_OPENMP` on arm64 **[V]**. This is a real constraint: 32-bit ARM (`armeabi-v7a`) is not supported by the official demo build.
  - Also documented: Termux CLI builds and NDK cross-compilation **[D]**.
- **Implemented vs planned:** inference, GGUF metadata, chat templates, GBNF grammars, `llguidance` constrained decoding (`docs/llguidance.md`), speculative decoding (`docs/speculative.md`), multimodal (`docs/multimodal.md`), embeddings endpoint, OpenAI-style **function calling with native per-model format handlers** (`docs/function-calling.md`) **[V]**. Backends: CPU (NEON/KleidiAI/SME2), plus GPU/NPU backends in-tree for other vendors (per `docs/backend/`) **[D]**.
- **Dependencies / hardware:** none beyond a C++ toolchain + NDK; RAM bound by model size + KV cache. Practical floor today: 1–4B parameter models in 4-bit for 6–8 GB RAM phones; 7–8B is tight **[A]** (must be measured).
- **Security / privacy:** no telemetry in the engine; no network code paths in the library. **The model file is the only binary risk** (GGUF is a data format parsed by C++ — fuzzing/robustness matters, plus supply-chain risk of downloading GGUF from third parties).
- **Integration model:** build the library + a thin JNI (`ai_chat.cpp` in the demo is exactly the pattern), expose as an Android library module; or use `llama.rn` (RN) which shows the same engine shipping in a JS stack.
- **Reuse:** engine + `common/chat.h` prompt/template plumbing + GGUF metadata reader + the demo's JNI/Kotlin `Flow` bridge. **Do not** vendor `llama-server` or the whole `common/` layer — it drags in CLI/server concerns.
- **Limits / risks:** fast-moving ABI/API churn; `minSdk 33` in the demo (relaxable, but unverified for lower SDKs); 32-bit unsupported in the demo; KV-cache RAM is the real product constraint; GGUF-only locks you out of vendor `.task`/`.litertlm` model ecosystems.

### 2.2 `google-ai-edge/LiteRT-LM` — Google's production LLM runtime

- **Repo / docs:** https://github.com/google-ai-edge/LiteRT-LM · https://ai.google.dev/edge/litert-lm
- **License:** Apache-2.0 **[V]**
- **Language / architecture:** C++ core, Bazel + CMake, with **Kotlin, Swift, Python, C APIs** (`kotlin/java/` directory exists **[V]**), Rust components (`Cargo.toml`), patched `llguidance` for constrained decoding (`PATCH.llguidance_*`) **[V]**.
- **Maintenance:** Very active. Last push 2026-12-09, latest release `v0.20.1` (2026-12-03), 7,037 stars, 820 open issues **[V]**.
- **Android compatibility:** README claims "Cross-Platform Support: Android, iOS, Web, Desktop, and IoT" and "GPU and NPU accelerators", "Tool Use: Function calling", plus a Kotlin API demo (`docs/api/kotlin/demo.gif`) **[V]**. Ships as `.litertlm` bundles (not GGUF).
- **Implemented vs planned:** on-device GenAI orchestration; README states it powers Chrome/Chromebook Plus/Pixel Watch experiences **[D]**. Release notes for v0.20.0 discuss NPU executor metadata, KV-cache updates on ring-buffer models, reproducible bundle builds **[V]**.
- **Dependencies / hardware:** LiteRT runtime; best GPU/NPU behaviour on recent Qualcomm/ARM/Google silicon; CPU fallback **[D]**.
- **Security / privacy:** Google-owned but a local runtime; no cloud dependency in the local path **[D]**. Same "parse untrusted model file" risk as GGUF.
- **Reuse:** Kotlin API surface and bundle format if you choose the Google model stack; the engine itself is a strong alternative to llama.cpp — *not* an add-on to it.
- **Limits / risks:** model ecosystem is narrower and Google-directed (`gemma-*`, `qwen*`, `phi-4`, `llama`) **[D]**; `.litertlm` bundling pipeline is Bazel-centric and less friendly to a self-contained NDK build; NPU behaviour is device-class dependent.

### 2.3 `google-ai-edge/gallery` — the best public Android GenAI reference app

- **Repo:** https://github.com/google-ai-edge/gallery · **License:** Apache-2.0 **[V]** · **Primary language:** **Kotlin** **[V]**
- **Maintenance:** Last push 2026-12-09, release `1.0.24` (2026-12-08), 25,665 stars **[V]**
- **Verified feature surface (from README) [V]:** on-device chat; **on-device ASR dictation and TTS** with selectable engines; **EmbeddingGemma-2 on-device semantic retrieval** demo; "Agent Skills" with tool augmentation loaded from a URL or community list; image/audio modalities; Android XR support.
- **Why it matters:** it is a working, Apache-2.0, Kotlin implementation of *exactly* the seams S1 + S2 (+ TTS) + S8 + S9 in one app. Reuse targets: model manager/downloader, chat UI state machine, permission prompts, ASR mic flow, embedding-retrieval demo. **Its "Agent Skills loaded from a URL" is also a cautionary anti-pattern for our threat model** (remote skill definitions = remote code/shape injection) — see `SECURITY_AND_PRIVACY_REVIEW.md`.
- **Risks:** it is a *showcase*, optimised for demos on flagship phones; not a product architecture; no persistent memory layer; no encryption story.

### 2.4 Other runtimes (verified metadata, secondary candidates)

| Project | License | Android evidence | Verdict |
|---|---|---|---|
| `google-ai-edge/LiteRT` (successor to TFLite) | Apache-2.0 [V] | Google's on-device framework; 3,438 open issues [V] | Foundation for `.tflite` models (VAD, embeddings, small models). Heavy issue volume. |
| `google-ai-edge/mediapipe` | Apache-2.0 [V] | Android examples built via `build_android_examples.sh` [V] | Tasks API (audio, text, vision). LLM Inference path has been superseded in Google guidance by LiteRT-LM **[A — verify]**. |
| `alibaba/MNN` (MnnLlmChat) | Apache-2.0 [V] | `apps/Android/MnnLlmChat` present [V] | Mature alternative, strong Chinese-model support, active (push 2026-12-09). Weak for GGUF. |
| `pytorch/executorch` | BSD [V] | LLM Android demo + XNNPACK/Qualcomm/MediaTek backends; `examples/models/llama` [V] | Best if you want PyTorch-native quantised models; heavier toolchain. 1,530 open issues [V]. |
| `mlc-ai/mlc-llm` | Apache-2.0 [V] | Android app + TVM compilation | Powerful but compiler-centric; last push 2026-11-21 [V]. |
| `microsoft/onnxruntime` (+ `-genai`) | MIT [V] | Android AAR + mobile builds | Best used *for the small models* (VAD, embeddings, speaker), not the 4B LLM. |
| `tetherto/qvac` | Apache-2.0 [V] | "GGUF, RAG, STT… cross-platform incl. Android" [D] | New (880 stars) SDK claiming much of our stack. Unproven; do not adopt wholesale. |
| `llamatik/Llamatik` | MIT [V] (repo metadata `NOASSERTION`, `LICENSE` = MIT) | Kotlin Multiplatform, Android target, LLM+STT+**agent framework+RAG** [D] | Interesting KMP shell; small (248 stars); too young to bet the product on, but worth reading. |

### 2.5 Existing Android LLM *apps* (architecture reference, not libraries)

| App | License | Stack | Reuse verdict |
|---|---|---|---|
| `google-ai-edge/gallery` | Apache-2.0 | Kotlin, LiteRT-LM | **Best reference**; permissive |
| `shubham0204/SmolChat-Android` | Apache-2.0 [V] | Kotlin, llama.cpp JNI | **Best "small, readable" reference** for S1 embedding in a Compose app; 933 stars, active (2026-12-03) |
| `a-ghorbani/pocketpal-ai` | MIT [V] | React Native + `llama.rn` | Good UX reference for model download/quant selection; RN stack conflicts with a Kotlin-native plan |
| `mybigday/llama.rn` | MIT [V] | C++/RN bridge, Android `jniLibs`, Hexagon NPU "experimental" [D] | Only if the product is RN. Otherwise read its JNI/threading model |
| `rikkahub/rikkahub` | **AGPL-3.0** [V] | Kotlin, multi-provider | Strong feature reference; **code reuse would force AGPL** |
| `Vali-98/ChatterUI` | **AGPL-3.0** [V] | RN | Reference only |
| `deepsense-ai/edge-slm` | MIT [V] | Native C++ RAG pipeline for SLMs on Android | Small but **directly on-topic** for S7 memory limits; stale (2024-04) [V] |

---

## 3. S2/S3 — Local ASR and VAD

### 3.1 `k2-fsa/sherpa-onnx` — the strongest single answer for Android speech

- **Repo / docs:** https://github.com/k2-fsa/sherpa-onnx · Android docs index: `k2-fsa.github.io/sherpa/onnx/android/index.html`
- **License:** Apache-2.0 **[V]** (note: *model* licenses vary per model — see §3.4)
- **Architecture:** C++ core over ONNX Runtime, with Kotlin/Java JNI bindings packaged as an **AAR** (`android/SherpaOnnxAar`) **[V]**
- **Maintenance:** Very active — last push 2026-12-09T15:27Z, release `v2.0.4` **same day**, 16,535 stars, 682 open issues **[V]**
- **Verified Android demo coverage [V]** — this is the decisive evidence, from `android/README.md`:
  `SherpaOnnx` (streaming ASR), `SherpaOnnx2Pass` (streaming + offline second pass), `SherpaOnnxVad`, `SherpaOnnxVadAsr`, **`SherpaOnnxSpeakerDiarization`**, **`SherpaOnnxSpeakerIdentification`**, `SherpaOnnxKws` (keyword spotting / wake word), `SherpaOnnxTts`, `SherpaOnnxForcedAlignment` (word timestamps), `SherpaOnnxAudioTagging`, **Wear OS variants**, `SherpaOnnxWebSocket`.
- **Packaging [V]** (`android/SherpaOnnxAar/README.md`): download `sherpa-onnx-v2.0.4-android.tar.bz2` from the project's GitHub release, copy `jniLibs/{arm64-v8a,armeabi-v7a,x86,x86_64}` into the module, `./gradlew :sherpa_onnx:assembleRelease` → a single `sherpa_onnx-2.0.4.aar`. Also ships an **F-Droid reproducible-build guide** with commit pinning and NDK stripping steps **[V]**.
- **Implemented vs planned:** all of the above are shipped demos, not roadmap items **[V]**. Streaming and non-streaming recognisers (zipformer/paraformer/whisper-family), Silero VAD, speaker embedding models, pyannote-segmentation-based diarization.
- **Dependencies / hardware:** ONNX Runtime (mobile); models are small (tens to hundreds of MB); diarization is the heaviest (segmentation + embedding + clustering) **[A]**.
- **Security / privacy:** fully local; no telemetry; the AAR is a native surface. Model files are the supply-chain risk.
- **Reuse:** **the AAR itself** + the demo apps' Kotlin glue (`SherpaOnnxVadAsr`, `SherpaOnnxSpeakerDiarization`, `SherpaOnnxSpeakerIdentification`). This is the highest-value reusable artefact found in the entire survey: it collapses S2+S3+S4 into one dependency.
- **Risks:** ONNX Runtime adds binary size; model-acquisition UX is on us; diarization accuracy on overlapping/noisy phone audio is unmeasured **[X]**; one dependency owning three subsystems is a concentration risk (mitigation: keep an `AsrEngine` interface so whisper.cpp remains swappable).

### 3.2 `ggml-org/whisper.cpp`

- **Repo:** https://github.com/ggml-org/whisper.cpp · **License:** MIT **[V]** · **Android:** `examples/whisper.android` (full Gradle project incl. `lib/`) **[V]**
- **Maintenance:** active, `v1.9.6` (2026-11-23), 56,056 stars, 383 open issues **[V]**
- **Verdict:** excellent, small, well-understood Whisper-family ASR with word-level timestamps. **No diarization and no VAD** (Whisper is a 30 s-window batch model) — you would bolt on Silero VAD + a separate speaker pipeline. Choose it if you want the smallest dependency count and only English-ish quality is fine; choose sherpa-onnx if you need diarization + streaming + wake word.

### 3.3 VAD and speaker tooling

| Project | License | Android route | Notes |
|---|---|---|---|
| `snakers4/silero-vad` | MIT **[V]** | `src/silero_vad/data/silero_vad.onnx` and `silero_vad_16k*.onnx` ship **in-repo** **[V]** → run via ORT Mobile or sherpa-onnx | Tiny, battle-tested; the pragmatic default even if you use sherpa-onnx's built-in VAD |
| `alphacep/vosk-api` | Apache-2.0 **[V]** | First-class `android/` + `kotlin/` + `java/` dirs **[V]** | Mature, small models, good for command grammar; ASR quality below modern zipformer/Whisper; 604 open issues [V] |
| `moonshine-ai/moonshine` | MIT — **code *and* models** ("Moonshine models are released under the MIT License by default… all streaming STT and all English-language models") **[V]** | C++/ONNX; Android integration exists in ecosystem but not verified here **[X]** | Notable because model weights are MIT: no gating, no weight-license ambiguity. Low-latency streaming design. English-centric. |
| `pyannote/pyannote-audio` | MIT (code) **[V]** | **Not Android** — PyTorch | Reference for the diarization *algorithm* (segmentation + embedding + clustering). Model weights are HF-gated, so weight licence is **[X]**; using it on-device means export/porting |
| `m-bain/whisperX` | BSD-2 **[V]** | Not Android (Python) | Reference for alignment + diarization orchestration; 26,611 stars, active |
| `wenet-e2e/wespeaker` | Apache-2.0 **[V]** | ONNX export path; runs on desktop | Speaker-verification embeddings; useful if you want custom voiceprint models |
| `modelscope/3D-Speaker` | Apache-2.0 **[V]** | Not Android | Speaker verification/diarization toolkit; sherpa-onnx already wraps compatible models |
| `speechbrain/speechbrain` | Apache-2.0 **[V]** | Not Android | Research toolkit; embeddings exportable |
| `NVIDIA-NeMo/Speech` | Apache-2.0 **[V]** | Not Android | Server-side diarization reference; heavy |

**Conclusion for S2–S4:** one Android-native library (sherpa-onnx) already demonstrates ASR + VAD + diarization + speaker-ID + wake word + word timestamps, all Apache-2.0, with a reproducible build recipe. Everything else in this space is either a reference implementation (Python) or a partial substitute.

---

## 4. S5 — Telegram: TDLib

### 4.1 `tdlib/td`

- **Repo / docs:** https://github.com/tdlib/td · https://core.telegram.org/tdlib/docs/
- **License:** **Boost Software License 1.0** **[V]** — confirmed by reading `LICENSE_1_0.txt` ("Boost Software License - Version 1.0 - August 17th, 2003") and the README ("`TDLib` is licensed under the terms of the Boost Software License"). BSL-1.0 is permissive, commercial-use friendly, attribution-in-source only. **This is not the restriction people usually fear about Telegram clients.**
- **Architecture:** C++17, CMake; JSON and JNI/C++ interfaces; official **Java** interface (`example/java/`) and **Android build scripts** (`example/android/`) **[V]**
- **Maintenance:** Last push 2026-12-08, 9,373 stars, 92 open issues **[V]**. **No GitHub releases** (`/releases/latest` → 404 **[V]**): versioning is by commit, so you must pin a commit SHA.
- **Verified Android build chain [V]** (`example/android/README.md`): `check-environment.sh` → `fetch-sdk.sh` → `build-openssl.sh` → `build-tdlib.sh`, producing `tdlib/libs`, `tdlib/java`, and `tdlib/tdlib.zip`; requires `android-34` platform + CMake 3.22.1; can target specific ABIs and min API; Docker build supported (`docker build --output tdlib .`); OpenSSL 1.1.1 default for "much smaller binary footprint and better performance"; JSON-only or JSON-via-Java interfaces available.
- **Implemented vs planned [D]:** the README states TDLib "takes care of all network implementation details, encryption and local data storage" and lists Android/iOS/Windows/macOS/Linux/WASM/watchOS as supported platforms — i.e. the Android path is maintained, not aspirational.
- **What TDLib gives us for the product:** message history retrieval and updates, search, media download, secret-chat support at the protocol level, its own encrypted local database (`tdlib` database key), and a documented API for incremental sync.
- **What it does *not* give us:** a *usable export of arbitrary history into our own schema* without writing a sync layer; a guarantee that our copy stays encrypted with *our* key; or any relief from…
- **The real constraint is not the licence, it is ToS + credentials:**
  - You must register your own `api_id`/`api_hash` with Telegram and cannot ship someone else's **[D/A]**.
  - Bulk automated reading of a user's own account sits in Telegram's "userbot" grey zone; scraping channels/groups you are in is a policy risk **[A → legal review required]**.
  - TDLib requires a phone-number login + code; on Android this interacts with SMS Retriever / notification-OTP handling **[X]**.
- **Security/privacy implications:** the TDLib local DB is encrypted with a key *we* supply; but logs (`TDLib` verbose logging) can contain plaintext message fragments — must be compiled out/disabled in release **[A, verify at build time]**. Media caching (photos/videos) inflates storage and must be excluded from memory ingestion by default.
- **Reuse:** TDLib as a prebuilt AAR (build it in CI from a pinned commit), plus a thin Kotlin coroutine/Flow wrapper (`TdApi` object update handler). **Do not** fork a full Telegram client for this.
- **Community wrappers found [V]:** `AkashPriyadarshii/tdlib-android` (prebuilt AAR CI for 4 ABIs, coroutine/Flow wrapper — 4 stars, **untrusted**), `kcvabeysinghe/EasyTDlib` (MIT boilerplate, 12 stars), `JettaXP/pixelGram-android` (GPL-3.0, 33 stars). Useful to read; **do not take a prebuilt native TDLib blob from a 4-star repo** for an app that holds a user's entire message archive.

### 4.2 Telegram clients (reference only, licence-blocked)

| Project | License | Note |
|---|---|---|
| `TelegramMessenger/Telegram-Android` (`DrKLO/Telegram`) | **GPL-2.0** **[V]** | Reference for TDLib usage, media pipeline, notification handling. Code reuse ⇒ your app is GPL-2.0. |
| `Telegram-FOSS-Team/Telegram-FOSS` | GPL-2.0 **[V]** | **Stale** (last push 2024-08-25 **[V]**). Not a base. |

---

## 5. S6/S7 — Personal memory, RAG, vector search, knowledge graphs

### 5.1 Named-by-you projects, honestly assessed

**Mycelia — `mycelia-tech/mycelia`** (`https://github.com/mycelia-tech/mycelia`), MIT, TypeScript, 34 stars, last push 2026-11-26, `dev` default branch **[V]**.
- README **[V]**: "Mycelia is your self-hosted AI memory and timeline" — voice/screenshot/text capture, "What did I say about X last May?", **VAD → Transcription → Conversation extraction → Summarization** pipeline, Whisper via "local GPU or any remote OpenAI-compatible server", live audio service for "Omi Local", D3.js multi-resolution interactive timeline, WAV export, audio playback.
- Stack evidence **[V]**: `deno.json` tasks (`deploy`, `doctor`, `audit:dependencies`), docs reference **MongoDB + Redis internal to Docker**, GPU service docs, hardening gates → **it is a server-side, Docker-compose, GPU-dependent application.**
- **Verdict:** *not* an Android dependency and *not* local-first in the mobile sense. **Genuinely valuable as an architecture reference** for exactly two things we need: (a) the audio ingestion state machine (VAD → ASR → conversation segmentation → summarisation with resumable stages), and (b) the multi-resolution timeline data model. **Zero code reuse on-device** (Deno/TS/Mongo/Redis/GPU all absent from Android).

**Screenpipe — `screenpipe/screenpipe`**, **LICENSE.md = "Screenpipe Commercial License"** **[V]** (verified: "Copyright (c) 2024-2026 Negentropy Labs… All rights reserved"; free only for personal/non-profit/evaluation ≤7 days; commercial use requires a paid licence). Platform table **[V]**: macOS (Apple Silicon + Intel), Windows 10/11, Linux x86_64 — **no Android, no iOS**. 22,720 stars, very active.
- **Verdict:** **exclude from the product on licence grounds alone**, and it is desktop-only besides. Its *ideas* are worth reading (accessibility-tree capture over OCR; per-pipe YAML capability gating with cryptographic tokens; layered OS-level enforcement "even a compromised agent cannot access denied data") — that last one is the single best design idea in the survey for our S9 permission model.

**Serenity / Sentient — no usable project found.** Targeted GitHub searches (`serenity+local+first+ai`, `sentient+android+ai`, `sentient+ai+open+source`) returned only unrelated small repos (a wellness web app, a crypto-lab grant project, a 0-star "sentient AI android app") **[V]**. **Statement: no verifiable open-source project matching these names and our problem was found. Referencing them as prior art would be inventing capability.** If you have specific URLs, they must be supplied and re-reviewed.

**Also named, verified:** `openrecall/openrecall` — AGPL-3.0, Python, **stale** (last push 2025-09-24) **[V]**; desktop screen-recall. Reference only.

### 5.2 Memory layers and RAG frameworks

| Project | License | Reality check |
|---|---|---|
| `mem0ai/mem0` | Apache-2.0 **[V]** | 70,268 stars, very active. **README explicitly says benchmarked scores come from the managed platform with "proprietary optimizations not available in the open-source SDK"** **[V]** — i.e. the OSS library is real but is not the product. Ships as library + self-hosted server (Docker, Qdrant/vector store, needs an LLM + embedder backend). Python/TS ⇒ **no Android runtime**. |
| `letta-ai/letta` (MemGPT) | Apache-2.0 **[V]** | Server platform (Postgres + vector store), last push 2026-10-18, 25,692 stars. Excellent source of *concepts* (core memory vs archival memory, self-editing memory blocks). Not embeddable. |
| `run-llama/llama_index` | MIT **[V]** | Ingestion/index abstractions, huge ecosystem, Python/TS. Reference for chunking/metadata strategy only. |
| `langchain-ai/langchain` | MIT **[V]** | 150k stars; enormous surface; Python/TS; **LangChain4j** exists for JVM but Android support is **[X]**. Do not adopt. |
| `microsoft/graphrag` | MIT **[V]** | The canonical "entity + relationship extraction → community summaries → graph RAG" pipeline. Python, LLM-heavy ingestion (expensive), but **the algorithm is exactly S6's "people, events, relationships"**. Port the *pattern*, not the code. |
| `karakeep-app/karakeep` (ex-Hoarder) | **AGPL-3.0** **[V]** | Self-hosted "bookmark everything" with AI tagging; 31,141 stars, active. Great UX/domain reference for capture + auto-tagging. Copyleft ⇒ reference only. |

**Framing that matters:** *every* production memory framework in this list assumes a server with a Python runtime and an unconstrained LLM budget. None of them fits inside an Android process. Our S6 must be a **hand-written Kotlin domain model** (people/events/decisions/relationships as first-class rows) with an *extraction pipeline* that borrows GraphRAG/mem0 *prompt patterns*, not their code.

### 5.3 Vector search and graphs on-device

| Project | License | Android reality |
|---|---|---|
| `objectbox/objectbox-java` | Apache-2.0 **[V]** (README + LICENSE.txt) | **Explicitly markets on-device vector search**: "lightweight yet powerful on-device database & vector database designed specifically for Java and Kotlin… perform superfast on-device vector search to empower your apps with RAG AI". Release `V5.4.2` (2026-05-06) **[V]**. **Caveat [V]:** the repo contains only Java/Kotlin modules (`objectbox-android`, `objectbox-java-api`, `objectbox-kotlin`, `objectbox-rxjava*`, `objectbox-meshsync-android`) — **the native core is not in the repository**; you consume a prebuilt `.so` from Maven. For a "fully independent" product this is a supply-chain consideration, and there is no open-source encryption algorithm to audit. |
| `asg017/sqlite-vec` | Apache-2.0 (repo metadata; upstream describes MIT/Apache dual) **[V]** | C, "runs anywhere", release `v0.1.9` (2026-03-31), 8,294 stars. **No mention of Android/iOS in the README [V]** → needs an NDK build + JNI shim (loadable extension needs SQLite built with extension support) **[X]**. Smallest-footprint option if it works. |
| `asg017/sqlite-vss` | MIT **[V]** | **Abandoned in practice** (last push 2024-05-05 **[V]**), Faiss-backed, heavy. Do not use. |
| `nmslib/hnswlib` | Apache-2.0 **[V]** | Header-only C++ → trivially NDK-buildable, tiny, proven. **Best "no-surprises" ANN primitive** if you want to own the index (persist vectors in SQLCipher, index in memory). |
| `unum-cloud/USearch` | Apache-2.0 **[V]** | Very active (2026-12-05), C++ with JNI/Java bindings, also does sparse + metrics. Good second choice. |
| `facebookresearch/faiss` | MIT **[V]** | Overkill and painful on Android. Reference only. |
| `kuzudb/kuzu` | MIT **[V]** | Embedded property graph **with vector + FTS built in** — architecturally ideal for S6… **but the project is archived** **[V]**: README now says "We are archiving the KuzuDB project here", last push 2025-10-10, 329 open issues. **Do not build on it.** |
| `cozo-org/cozo` | — | **404 / gone** (`cozo-org/cozo` not found **[V]**); only a 0-star unmaintained mirror-like repo surfaced. Excluded. |

**Conclusion for S7:** there is no mature, Apache/MIT, *actively-maintained, Android-verified* embedded vector DB. The realistic options are (a) ObjectBox (fast path, closed core, no open encryption audit), (b) own index: `hnswlib`/`USearch` + SQLCipher-stored vectors (full control, more work), (c) `sqlite-vec` if the NDK build pans out **[X]**. Graph: **do not adopt a graph database** — encode relationships as relational tables in the same encrypted SQLite; the personal graph is small (thousands of nodes, not millions).

### 5.4 On-device embeddings

| Option | License | Note |
|---|---|---|
| `MinishLab/model2vec` | MIT **[V]** | **Static** embeddings ("Fast State-of-the-Art Static Embeddings"): a token-embedding lookup + pooling → no transformer forward pass. Practically the only embedding family that is *trivially* cheap on a phone (also exportable to a tiny ONNX/TFLite graph). Quality below transformer embedders **[A → measure]**. |
| EmbeddingGemma / `.task` / `.tflite` embedders | weights licence **[X]** (HF unreachable) | Google ships an on-device text embedder and the Gallery app demonstrates EmbeddingGemma-2 retrieval **[V]**. Recommended for quality; **licence must be checked before shipping**. |
| llama.cpp embedding mode (bge/nomic/GTE GGUFs) | weights **[X]** | One runtime, two jobs (chat + embed). Costs RAM/time: you must load a second model or swap, which on a phone means visible latency **[A]**. |
| `shubham0204/Sentence-Embeddings-Android` | Apache-2.0 **[V]** | 76 stars, last push 2025-09; small reference for running sentence-transformers ONNX in Kotlin. Useful sample, not a foundation. |

---

## 6. S9 — Agents and tool calling

| Approach | Evidence | Assessment |
|---|---|---|
| **llama.cpp native function calling + GBNF/llguidance** | `docs/function-calling.md` **[V]**: OpenAI-style function calling, native handlers for Llama 3.1/3.3, Hermes 2/3, Qwen 2.5(+Coder), Mistral Nemo, Functionary, Command R7B, GPT-OSS; "Generic tool call is supported when the template isn't recognized"; parallel tool calls opt-in; `docs/llguidance.md` for constrained decoding | **The practical primitive**: keep tool schemas in Kotlin, render them into the chat template, constrain output with a grammar, validate JSON before executing. No agent framework needed on-device. |
| **LiteRT-LM tool use** | README lists "Tool Use: Function calling support for agentic workflows" **[V]**; bundles carry tool metadata | Equivalent primitive on the Google stack. |
| **`modelcontextprotocol/kotlin-sdk`** | Kotlin, official MCP SDK, 1,499 stars, active (2026-12-09), licence mid-transition MIT→Apache-2.0 **[V]** | Interesting for a **local** MCP server inside the app (tools exposed to the LLM through a typed protocol, and optionally to a desktop client). Adds protocol surface and attack surface; only worth it if you want MCP compatibility as a product feature. |
| `guidance-ai/guidance` (MIT), `dottxt-ai/outlines` (Apache-2.0) **[V]** | Python | Reference for constrained-decoding *semantics* only. |
| Screenpipe's per-pipe capability model | README **[V]**: YAML `allow-apps/deny-apps/allow-content-types/allow-raw-sql` frontmatter, "enforced deterministically… three layers… per-pipe cryptographic tokens" | **Port the idea**: every tool call carries a capability token bound to (tool, resource scope, time window); enforcement lives in the tool executor, not in the prompt. |
| Gallery "Agent Skills from a URL" | README **[V]** | **Anti-pattern for us** — remote skill/tool definitions are a remote-influence channel. |

**Framing:** agent frameworks for Python/cloud assume a trusted executor and an unbounded model. Our requirement is the opposite: a *small, closed* tool set, deterministic argument validation, human confirmation for state-changing actions, and full audit logging. That is 1–3k lines of Kotlin, not a dependency.

---

## 7. S10 — Encrypted storage and key management

| Project | License | Android status |
|---|---|---|
| `sqlcipher/sqlcipher` | **BSD-3-Clause** **[V]** | SQLite fork with 256-bit AES page encryption; 7,350 stars; active (2026-12-01). |
| `sqlcipher/sqlcipher-android` | BSD-3-Clause (Zetetic) **[V]** | **The Android integration layer**, verified from `README.md` **[V]**: replaces `android.database.sqlite`, "supports Android API 23 and up on `armeabi-v7a`, `x86`, `x86_64`, and `arm64-v8a`", consumed as `net.zetetic:sqlcipher-android:4.21.0@aar` from Maven Central (Community edition) or a local AAR. 284 stars. |
| `cashapp/sqldelight` | Apache-2.0 **[V]** | Compile-time-safe Kotlin SQL; works with any `SupportSQLiteOpenHelper`-compatible driver ⇒ SQLCipher-compatible **[A — verify driver]**; 375 open issues. |
| androidx Room | Apache-2.0 | The default ORM; `RoomDatabase` + SQLCipher `SupportFactory` is a well-trodden path **[A — verify current artifact pairing]**. |
| `tink-crypto/tink-java` | Apache-2.0 **[V]** | Streaming AEAD, deterministic AEAD, key rotation; Android-friendly; the right tool for *file* encryption (audio blobs, model-adjacent secrets), not for DB pages. |
| Android Keystore + `BiometricPrompt` | platform | Non-exportable keys, hardware-backed where available. **[D]** |
| `androidx.security:security-crypto` (EncryptedSharedPreferences) | Apache-2.0 | **Deprecated upstream [D — confirm against current release notes]**; do not design around it. |
| `signalapp/libsignal` | **AGPL-3.0** **[V]** | Rust; legitimate only if you need the Signal Protocol (you don't) — and it would make the app AGPL. |
| `signalapp/Signal-Android` | **AGPL-3.0** **[V]** | Best-in-class reference for SQLCipher key handling, backup exclusion, screenshot protection, and `FLAG_SECURE` hygiene — **read, do not copy**. |

**Design implication:** encryption is the one area where the survey found *no* missing pieces. SQLCipher (page-level) + Tink (blob-level) + Keystore-wrapped key + Argon2/PBKDF2 fallback for passphrase unlock covers the brief. The hard part will be **key lifecycle** (unlock, rotation, migration, "forgot passphrase"), not component selection.

---

## 8. S11 — Background processing, audio capture, lifecycle

| Concern | Available proven pieces | Evidence |
|---|---|---|
| Long-running transcription/sync | **Foreground service with `foregroundServiceType`** (`microphone`, `dataSync`, `mediaPlayback`) + `WorkManager` for deferrable work | Android platform contract **[D]**; `androidx/work` is not a GitHub repo (`androidx/work` → 404 **[V]**), so cite AOSP/AndroidX docs, not a repo |
| Audio capture | `AudioRecord`/`MediaRecorder`; **`google/oboe`** (Apache-2.0 **[V]**, 4,147 stars, active) for low-latency/AAudio paths | Oboe is C++; only needed for pro-audio latency, not for 16 kHz mono capture **[A]** |
| Audio playback / media session | `androidx/media` (Media3, Apache-2.0 **[V]**, 3,117 stars, active) | Also gives `MediaSession` integration so recording/playback appears in system controls |
| Continuous capture with consent | Platform constraints: mic access is blocked from background on modern Android; screen/notification access needs `MediaProjection`/`NotificationListenerService` (explicit user grants, revocable) | **[D]**; this is the single biggest UX/legal design constraint for the "always-on personal AI" ambition |
| Doze / battery | WorkManager constraints + `setForeground` + inexact alarms; OEM killers (Xiaomi/Huawei/Samsung) require user enablement flows | **[D]/[A]** — OEM behaviour must be measured on target devices |
| Process death / resumability | `SavedStateHandle`, persistent job queue in SQLite (work items with state machine), idempotent pipeline stages | Pattern verified as *the* pattern in Mycelia's staged pipeline **[V/D]** |

**Reality check:** "record everything continuously" is not implementable on modern Android without (a) a persistent foreground-service notification with `microphone` type, (b) explicit user consent per session or a clearly-consented continuous mode, and (c) ongoing OS-level battery/notification pressure. This is a **product constraint to design around**, not a library gap.

---

## 9. Cross-cutting findings

1. **Kotlin-native is not a preference, it is the cost curve.** The Apache-2.0 Android references with real depth are Kotlin (`gallery`, `SmolChat`); the Android-native reusable speech stack is a Kotlin AAR (`sherpa-onnx`); TDLib's official Android path ends in a JNI Java interface. An RN/Flutter shell (PocketPal, ChatterUI, qvac, Llamatik) buys UI speed and pays in native-bridge debugging for exactly our hardest seams (audio + TDLib + crypto + long-running jobs).
2. **Licence risk is concentrated in AGPL reference apps, not libraries.** Every *library* we'd ship is MIT/Apache/BSD/BSL. Every *app* with the features we want (`rikkahub`, `ChatterUI`, `Signal-Android`, `openrecall`, `karakeep`, `blabbertabber`) is AGPL/GPL. Reading them is free; copying ends the product's licensing freedom. One exception to watch: **Screenpipe is now commercial-licence-only** and must not enter the codebase.
3. **The "memory framework" layer is a mirage for mobile.** mem0/letta/llama_index/LangChain/GraphRAG all assume Python + server + cheap LLM calls. Total reusable-in-Kotlin code: ~0. Reusable: prompt patterns, memory taxonomy, extraction schemas.
4. **Speech is the one area where one dependency does three jobs.** Apache-2.0 sherpa-onnx ships verified Android demos for ASR + VAD + diarization + speaker-ID + wake word + forced alignment + TTS.
5. **Telegram's problem is policy, not code.** TDLib is BSL-1.0 and has a maintained Android build; the constraints are `api_id`, ToS on account automation, and the fact that TDLib has no releases → pin a commit, build your own AAR in CI.
6. **Vector/graph storage is the weakest link.** No actively-maintained, Android-verified, Apache/MIT, open-source embedded vector DB with encryption. This is the highest-risk build-vs-buy decision in the whole product (`OPEN_QUESTIONS.md` #3).
7. **"Fully offline" is achievable for AI, but not for Telegram.** Stated plainly because the brief lists both: message sync requires network. Offline = inference, memory, search, transcription, agent. Network = Telegram transport (and model downloads).
8. **Two named projects were not usable as imagined**: Mycelia is a self-hosted Deno/Mongo/GPU server (great pipeline reference, zero Android reuse); Serenity/Sentient could not be found at all.

---

## 10. Sources

Repository metadata, releases, licences and directory listings fetched via the GitHub REST API on 2026-12-09; raw table in `research/data/repos.tsv`. Files read directly (raw content API): `llama.cpp/{docs/android.md, docs/function-calling.md, examples/llama.android/app/build.gradle.kts, examples/llama.android/lib/src/main/cpp/CMakeLists.txt}`, `whisper.cpp/examples/whisper.android/*` (listing), `sherpa-onnx/android/{README.md, SherpaOnnxAar/README.md}`, `tdlib/td/{README.md, LICENSE_1_0.txt, example/android/README.md}`, `LiteRT-LM/README.md`, `gallery/README.md`, `mycelia/README.md` + `deno.json`, `screenpipe/{README.md, LICENSE.md}`, `mem0/README.md`, `objectbox-java/README.md` + root listing, `sqlcipher-android/{README.md, LICENSE}`, `sqlcipher/sqlcipher` metadata, `llama.rn/README.md`, `kuzu/README.md`, `silero-vad/src/silero_vad/data` (listing), `executorch/{LICENSE, examples/*}`, `moonshine/LICENSE`, `Llamatik/LICENSE`, `kotlin-sdk/LICENSE`.

Not reachable in this environment (therefore not cited as fact): huggingface.co and all model cards/weights; `k2-fsa.github.io`; `docs.objectbox.io`; `developer.android.com`; `ai.google.dev`.

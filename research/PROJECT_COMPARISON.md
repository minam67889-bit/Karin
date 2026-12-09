# PROJECT COMPARISON — Weighted matrices and candidate shortlists

**Companion to:** `PROJECT_LANDSCAPE.md` (evidence and per-project detail), `COMPONENT_EVALUATION.md` (decisions & seams), `SECURITY_AND_PRIVACY_REVIEW.md`, `OPEN_QUESTIONS.md`
**Snapshot:** 2026-12-09

---

## 1. Scoring method (and its limits)

Nine criteria, scored 1–5 against **this product's** requirements, not general merit:

| Criterion | 1 means | 5 means | Weight |
|---|---|---|---|
| **Technical maturity** | prototype / single author | years of production use, broad adoption, test coverage | 20 % |
| **Android compatibility** | no Android path, Python-only | verified Android artefact (AAR/JNI/demo) in-tree | 25 % |
| **Offline capability** | requires cloud/service | fully local execution, no network needed | 15 % |
| **Privacy** | telemetry/cloud by default | local-only, auditable, no exfiltration paths | 10 % |
| **Performance on mobile** | server-class only | designed for and measured on phones | 10 % |
| **Integration complexity** (inverted: 5 = easy) | multi-toolchain, glue-heavy | drop-in Android dependency | 8 % |
| **Maintenance burden** (5 = low burden) | archived/abandoned or churning daily | steady releases, responsive, stable API | 6 % |
| **License compatibility** (5 = permissive, ship-safe) | AGPL / commercial-only | MIT / Apache-2.0 / BSD / BSL-1.0 | 6 % |

**Honesty rules applied:**

- A score is only ≥4 on **Android compatibility** if an Android artefact or demo was **verified in the repo** during this survey. "Supports Android" in a README with no artefact visible ⇒ max 3.
- **Performance is not measured** in this survey. Scores reflect design intent and published claims; treat any 4–5 as *"plausible, unmeasured"*.
- Weights are the product's *current* value judgement. Changing the weights changes the ranking — the ranking is not a fact, the **evidence column is**.

---

## 2. S1 — LLM runtime

| Project | Maturity | Android | Offline | Privacy | Perf | Ease | Maint. | Licence | **Weighted** |
|---|---|---|---|---|---|---|---|---|---|
| **llama.cpp** | 5 | 5 | 5 | 5 | 4 | 3 | 4 | 5 | **4.63** |
| **LiteRT-LM** | 4 | 5 | 5 | 4 | 4 | 3 | 4 | 5 | **4.35** |
| MNN (MnnLlmChat) | 4 | 4 | 5 | 5 | 4 | 3 | 4 | 5 | **4.16** |
| ExecuTorch | 3 | 3 | 5 | 5 | 3 | 2 | 3 | 5 | **3.34** |
| MLC-LLM | 3 | 3 | 5 | 5 | 3 | 2 | 3 | 5 | **3.34** |
| onnxruntime-genai | 3 | 3 | 5 | 5 | 3 | 2 | 3 | 5 | **3.34** |
| qvac (SDK) | 1 | 2 | 4 | 4 | 2 | 3 | 2 | 5 | **2.26** |

**Reasoning notes.**
- llama.cpp wins on breadth (GGUF ecosystem, grammars, function calling, embeddings) and on the only *verified* Android JNI+Kotlin example that is first-party. Its deductions: `minSdk 33` + **arm64-v8a/x86_64 only** in the demo CMake (`FATAL_ERROR: Unsupported ABI`) and API churn. **[V]**
- LiteRT-LM is the credible alternative, not an addition: Apache-2.0, Kotlin API, GPU/NPU, tool use, Google production use. It loses only because the model-bundle ecosystem is narrower and the build system is Bazel-first.
- **Do not run two LLM runtimes.** `OPEN_QUESTIONS.md` #1 covers the bake-off.

**Winner:** **llama.cpp** (primary), **LiteRT-LM** (challenger, decide by Spike-1 on real devices).

---

## 3. S2 — ASR

| Project | Maturity | Android | Offline | Privacy | Perf | Ease | Maint. | Licence | **Weighted** |
|---|---|---|---|---|---|---|---|---|---|
| **sherpa-onnx** | 5 | 5 | 5 | 5 | 4 | 4 | 5 | 5 | **4.78** |
| whisper.cpp | 5 | 4 | 5 | 5 | 3 | 3 | 5 | 5 | **4.40** |
| Vosk | 4 | 4 | 5 | 5 | 4 | 4 | 3 | 5 | **4.22** |
| Moonshine | 3 | 3 | 5 | 5 | 4 | 3 | 4 | 5 | **3.72** |
| pyannote-audio (ASR no; diarization yes) | 5 | 1 | 4 | 4 | 2 | 1 | 4 | 4 | *see S4* |

**Notes.** sherpa-onnx scores 5 on Android because `android/` contains *seventeen* demo projects including `SherpaOnnxVadAsr`, `SherpaOnnxSpeakerDiarization`, `SherpaOnnxSpeakerIdentification`, `SherpaOnnxKws`, plus an AAR build recipe and an F-Droid reproducible-build guide **[V]**. whisper.cpp is the safer, smaller, better-known engine but forces you to build VAD and diarization separately, and its batch-window model is awkward for continuous capture **[A]**.

**Winner:** **sherpa-onnx** (with `whisper.cpp` kept as a design-time fallback behind an `AsrEngine` interface).

---

## 4. S3 — VAD

| Project | Maturity | Android | Offline | Perf | Licence | **Weighted** |
|---|---|---|---|---|---|---|
| **Silero VAD (onnx in-repo)** | 5 | 4 | 5 | 5 | 5 | **4.71** |
| sherpa-onnx built-in VAD | 4 | 5 | 5 | 5 | 5 | **4.61** |
| WebRTC VAD (BSD, energy-based) | 5 | 4 | 5 | 5 | 5 | 4.61 (but quality 2) |
| Picovoice (proprietary) | 5 | 5 | 5 | 5 | 1 | excluded |

**Notes.** `silero_vad.onnx` / `silero_vad_16k*.onnx` ship **inside** the MIT repo **[V]** — no gated download, no weight-licence ambiguity. If sherpa-onnx is adopted, use its VAD binding to avoid a second runtime, but keep the model file provenance explicit.

**Winner:** **Silero VAD** (via sherpa-onnx's binding, or ORT Mobile directly).

---

## 5. S4 — Speaker ID / diarization

| Project | Maturity | Android | Offline | Privacy | Perf | Licence | **Weighted** |
|---|---|---|---|---|---|---|---|
| **sherpa-onnx diarization + speaker-ID demos** | 4 | 5 | 5 | 5 | 3 | 5 | **4.46** |
| pyannote-audio | 5 | 1 | 3 | 3 | 2 | 4 | 2.94 |
| WeSpeaker (ONNX export) | 3 | 2 | 4 | 5 | 3 | 5 | 3.21 |
| 3D-Speaker | 3 | 1 | 4 | 5 | 2 | 5 | 2.70 |
| SpeechBrain | 4 | 1 | 4 | 5 | 2 | 5 | 2.86 |
| NeMo | 5 | 1 | 4 | 5 | 1 | 5 | 2.86 |
| blabbertabber (Android app) | 2 | 4 | 5 | 5 | 2 | 1 (AGPL) | 3.06 |

**Notes.** Every accurate diarization pipeline in the open-source world is PyTorch/Python; the *only* Android-executable path verified here is sherpa-onnx's ONNX pipeline (segmentation + embedding + clustering). Accuracy on single-mic phone audio with overlap is **unmeasured [X]** — this is Spike-3. `blabbertabber` is an old AGPL Java Android diarization app: useful as a warning about how bad the results were in the pre-neural era, not as a component.

**Winner:** **sherpa-onnx** (diarization + speaker-identification models).

---

## 6. S5 — Telegram

| Project | Maturity | Android | Offline | Privacy | Licence | Integration | **Weighted** |
|---|---|---|---|---|---|---|---|
| **TDLib (own AAR from pinned commit)** | 5 | 5 | 2 (network-bound) | 4 | 5 (BSL-1.0) | 3 | **4.28** |
| Telegram-Android (GPL-2.0 app) | 5 | 5 | 2 | 4 | 1 | 2 | 3.34 |
| Telegram-FOSS (GPL-2.0, stale) | 3 | 5 | 2 | 4 | 1 | 2 | 2.90 |
| Community TDLib AAR repos (≤12★) | 1 | 4 | 2 | 2 | 4 | 5 | 2.55 |
| Web Telegram API / MTProto hand-rolled | 1 | 1 | 2 | 3 | 5 | 1 | 1.58 |

**Notes.**
- "Offline 2" is intrinsic: message *sync* needs network. Everything downstream of sync (search, memory, agent) is offline.
- Licence is **BSL-1.0 [V]**, i.e. ship-safe with attribution; the risk is **policy** (`api_id` ownership + ToS on account automation), not licence. See `SECURITY_AND_PRIVACY_REVIEW.md` §6.
- TDLib has **no GitHub releases** (`releases/latest` → 404 **[V]**) → build from a pinned SHA in CI, produce your own AAR, sign and hash it.
- Community prebuilt-AAR repos score low on privacy: a 4-star repo handing you a prebuilt native blob that holds a user's entire message archive is not an acceptable trust boundary.

**Winner:** **TDLib**, self-built.

---

## 7. S6 — Personal memory / knowledge model

| Project | Reusable in Kotlin? | Maturity | Licence | **Verdict** |
|---|---|---|---|---|
| GraphRAG (`microsoft/graphrag`) | No (Python) | 5 | MIT | **Pattern source**: entity/relationship extraction, community summaries |
| mem0 | No (Python/TS, server) | 4 | Apache-2.0 | **Pattern source**: fact extraction/add/update/delete ops; README admits the OSS SDK is not the managed product **[V]** |
| Letta | No | 4 | Apache-2.0 | **Pattern source**: core vs archival memory, self-editing blocks |
| Mycelia | No (Deno/Mongo/Redis/GPU) | 2 | MIT | **Pattern source**: staged audio pipeline, multi-resolution timeline **[V]** |
| Karakeep | No (Next.js) | 4 | AGPL-3.0 | **UX/domain reference** for capture + auto-tagging |
| SQLite/SQLDelight/Room | **Yes** | 5 | permissive | **The actual substrate** |

**Winner:** **hand-written Kotlin domain model on encrypted SQLite** — no framework. This is the survey's clearest "build, don't buy" conclusion, and it is forced by runtime, not taste.

---

## 8. S7 — Vector search / retrieval

| Project | Maturity | Android | Offline | Privacy | Perf | Ease | Maint. | Licence | **Weighted** |
|---|---|---|---|---|---|---|---|---|---|
| **own index: hnswlib + SQLCipher-stored vectors** | 4 | 4 | 5 | 5 | 4 | 2 | 4 | 5 | **4.19** |
| **ObjectBox (vector search)** | 4 | 5 | 5 | 3 (closed native core **[V]**) | 5 | 5 | 4 | 4 | **4.47** |
| sqlite-vec | 3 | 2 (unverified **[X]**) | 5 | 5 | 3 | 2 | 3 | 4 | **3.06** |
| USearch | 4 | 3 | 5 | 5 | 4 | 3 | 4 | 5 | **3.90** |
| Kuzu | 3 | 2 | 5 | 5 | 3 | 2 | 1 (**archived** **[V]**) | 5 | **3.02** |
| FAISS | 5 | 2 | 5 | 5 | 3 | 1 | 4 | 5 | **3.10** |
| sqlite-vss | 2 | 1 | 5 | 5 | 2 | 1 | 1 (stale 2024 **[V]**) | 5 | **2.24** |
| Qdrant / vector servers | 5 | 1 | 4 | 4 | 3 | 1 | 4 | 4 | *excluded: not embedded* |

**Notes.**
- ObjectBox has the best raw score **and** the weakest audit story: the repo contains bindings only; the native core arrives as a prebuilt binary, and the core's encryption implementation is not open for review **[V]**. For a product whose promise is "fully encrypted local data" + "fully independent", that is a material caveat, not a footnote.
- The own-index option scores lower on ease by construction (you implement persistence, re-indexing, deletes, and hybrid fusion), but it puts vectors inside the same SQLCipher page encryption as everything else — one crypto boundary instead of two.
- `sqlite-vec` is the most elegant fit **if** the NDK build works; Android support is not mentioned in its README **[V]** ⇒ Spike-4.

**Winner:** **own index (hnswlib/USearch) inside SQLCipher** for the product's first release; **ObjectBox** as the accelerated path if memory/vector throughput becomes the bottleneck (accepting the closed-core caveat). Decision deferred to Spike-4.

---

## 9. S8 — Embeddings

| Option | Maturity | Android | Offline | Perf | Licence | **Verdict** |
|---|---|---|---|---|---|---|
| EmbeddingGemma-class `.tflite`/`.task` | 4 | 5 | 5 | 4 | **[X] weights** | Best quality/size if licence clears |
| llama.cpp embedding mode (bge/nomic/GTE GGUF) | 5 | 5 | 5 | 3 | 5 (engine) / **[X]** weights | One runtime, but model swapping cost |
| **model2vec** | 3 | 4 | 5 | **5** | MIT | Cheapest by far; quality **[X]** |
| Sentence-Transformers ONNX exports | 4 | 3 | 5 | 3 | 5 (Apache) | Workable, needs size discipline |

**Winner:** decide by measurement (Spike-5). Default plan: **one small transformer embedder via ONNX**, with **model2vec as the guaranteed-cheap fallback** if indexing latency or RAM blows the budget.

---

## 10. S9 — Agent / tool calling

| Approach | Maturity | Android | Privacy | Ease | Licence | **Verdict** |
|---|---|---|---|---|---|---|
| **llama.cpp function calling + GBNF/llguidance, tools in Kotlin** | 4 | 5 | 5 | 3 | 5 | **Winner** |
| LiteRT-LM tool use | 4 | 5 | 4 | 3 | 5 | Equivalent on Google stack |
| MCP Kotlin SDK (local server) | 3 | 5 | 4 | 3 | 4 (MIT→Apache transition **[V]**) | Optional product feature, not a foundation |
| LangChain4j / Semantic Kernel | 4 | **[X]** | 4 | 2 | 5 | Rejected: JVM-server assumptions |
| smolagents / guidance / outlines | 4 | 1 | 4 | 2 | 5 | Rejected: Python |

**Winner:** **constrained decoding + Kotlin tool registry + capability tokens**, borrowing Screenpipe's enforcement model (deny by default, three-layer enforcement, no reliance on prompt compliance **[V]**).

---

## 11. S10 — Encrypted storage & crypto

| Component | Maturity | Android | Privacy | Ease | Licence | **Weighted** |
|---|---|---|---|---|---|---|
| **SQLCipher + sqlcipher-android** | 5 | 5 | 5 | 4 | 5 (BSD-3) | **4.85** |
| **Tink (streaming AEAD)** | 5 | 4 | 5 | 4 | 5 | 4.63 |
| **Android Keystore + BiometricPrompt** | 5 | 5 | 5 | 4 | platform | 4.85 |
| SQLDelight | 4 | 5 | 5 | 4 | 5 | 4.55 |
| Room | 5 | 5 | 5 | 5 | 5 | 4.85 |
| libsignal | 5 | 3 | 5 | 2 | **1 (AGPL)** | 3.42 |
| androidx.security-crypto | 3 | 5 | 4 | 5 | 5 | 3.90 (deprecated **[D]**) |

**Note.** `sqlcipher-android` verified: API 23+, four ABIs, Maven Central Community artefact `net.zetetic:sqlcipher-android:4.21.0@aar` **[V]**. This layer is *solved*; the work is key lifecycle design.

---

## 12. S11 — Background / audio / lifecycle

| Component | Maturity | Android | Ease | Licence | Verdict |
|---|---|---|---|---|---|
| Foreground services (`microphone`/`dataSync` types) | 5 | 5 | 4 | platform | Required |
| WorkManager | 5 | 5 | 5 | Apache-2.0 | Required for deferrable jobs |
| Media3 / `androidx/media` | 5 | 5 | 4 | Apache-2.0 **[V]** | Playback + MediaSession |
| Oboe | 4 | 5 | 3 | Apache-2.0 **[V]** | Only if low-latency capture is needed |
| `AudioRecord` (platform) | 5 | 5 | 5 | platform | Default capture path |
| Persistent job queue in SQLite | 4 | 5 | 3 | — | **Build it**; the resumability requirement forces it |

---

## 13. Licence compatibility matrix (ship-safety)

| Licence | Projects in scope | Ship in a proprietary/closed app? | Obligations / notes |
|---|---|---|---|
| **MIT** | llama.cpp, whisper.cpp, silero-vad, moonshine (code+models), model2vec, FAISS, llama_index, LangChain, GraphRAG, sqlite-vss, Llamatik, llama.rn, PocketPal, mycelia, guidance | **Yes** | Attribution (LICENSE text) |
| **Apache-2.0** | sherpa-onnx, LiteRT, LiteRT-LM, MediaPipe, MNN, mem0, letta, sqlite-vec, hnswlib, USearch, ObjectBox bindings, Tink, SQLDelight, Media3, Oboe, qvac, outlines | **Yes** | NOTICE file, patent grant, state changes |
| **BSD-3 / BSD-2** | SQLCipher, sqlcipher-android (Zetetic), ExecuTorch, whisperX | **Yes** | Attribution, no endorsement |
| **BSL-1.0** | TDLib | **Yes** | Attribution in source docs only |
| **MPL-2.0** | (cozo — gone) | Yes, file-level copyleft | n/a |
| **GPL-2.0** | Telegram-Android, Telegram-FOSS | **No** (unless whole app GPL) | Reference only |
| **AGPL-3.0** | Signal-Android, libsignal, RikkaHub, ChatterUI, openrecall, karakeep, blabbertabber | **No** | Network-copyleft; catastrophic for a product |
| **Commercial / source-available** | **Screenpipe** | **No** | Personal/non-profit/eval-≤7-days only **[V]** |
| **Unverified (weights)** | Gemma/Qwen/Whisper/EmbeddingGemma/pyannote model files | **Unknown** | HF unreachable; must be checked per model before shipping **[X]** |

**Rule for the team:** an AGPL file entering the repo is a product-killing event, and it is far easier to do by accident (`copy-paste from RikkaHub`) than on purpose. Reference apps must live outside the build graph.

---

## 14. Maintenance-risk board (as of 2026-12-09)

| Project | Last push | Latest release | Risk |
|---|---|---|---|
| llama.cpp | 2026-12-09 | v1.1.1 (2026-12-04) | **Churn** — daily commits; pin & vendor. Version scheme changed to semver (watch). |
| sherpa-onnx | 2026-12-09 | v2.0.4 (2026-12-09) | Churn, but demo apps are stable API references |
| LiteRT-LM | 2026-12-09 | v0.20.1 (2026-12-03) | Pre-1.0; breaking changes in release notes |
| TDLib | 2026-12-08 | **none (404)** | Pin commit SHA; build in CI |
| ObjectBox | 2026-11-17 | V5.4.2 (2026-05-06) | Vendor-managed; closed core |
| sqlite-vec | 2026-05-18 | v0.1.9 (2026-03-31) | Pre-1.0, slow cadence |
| Silero VAD | 2026-11-26 | — | Stable |
| mem0 | 2026-12-09 | ts-v3.3.1 | Fast-moving, platform-first |
| Kuzu | 2025-10-10 | — | **Archived** |
| sqlite-vss | 2024-05-05 | — | **Dead** |
| OpenRecall | 2025-09-24 | — | Stale |
| Telegram-FOSS | 2024-08-25 | — | Stale |
| Screenpipe | active | app-v2.7.207 | **Licence-blocked**, desktop-only |

---

## 15. Consolidated shortlist (strongest candidate per subsystem)

| Subsystem | Primary | Fallback / challenger | Confidence |
|---|---|---|---|
| S1 LLM runtime | **llama.cpp** | LiteRT-LM | **High** (one real bake-off needed) |
| S2 ASR | **sherpa-onnx** | whisper.cpp | **High** |
| S3 VAD | **Silero VAD** (via sherpa-onnx) | — | **Very high** |
| S4 diarization / speaker ID | **sherpa-onnx** | WeSpeaker ONNX (custom) | **Medium** (accuracy unmeasured) |
| S5 Telegram | **TDLib (self-built AAR)** | — | **High** (technical) / **Low** (policy — legal review) |
| S6 memory model | **Kotlin domain model on SQLCipher** | — | **High** (nothing else is possible) |
| S7 vector search | **hnswlib/USearch in SQLCipher** | ObjectBox | **Medium** (Spike-4) |
| S8 embeddings | small transformer embedder (ONNX) | model2vec | **Medium** (licence + measurement) |
| S9 agent | **constrained decoding + Kotlin tool registry + capability tokens** | MCP Kotlin SDK | **High** |
| S10 encryption | **SQLCipher + Tink + Keystore** | — | **Very high** |
| S11 background | **Foreground service + WorkManager + SQLite job queue** | — | **High** |
| S12 shell | **Kotlin + Compose**, referenced against `google-ai-edge/gallery` and `SmolChat` (Apache-2.0) | — | **High** |

**What is *not* on this shortlist and why:** any memory framework (no Android runtime), any graph database (Kuzu archived, Cozo gone, and the data is small), any full application (licence + scope), Screenpipe (licence), Serenity/Sentient (don't exist as described), Mycelia code (server stack — reference only).

# OPEN QUESTIONS — Unknowns, spikes, and decisions that must be made before Stage 2

**Companion to:** `PROJECT_LANDSCAPE.md`, `PROJECT_COMPARISON.md`, `COMPONENT_EVALUATION.md`, `SECURITY_AND_PRIVACY_REVIEW.md`
**Snapshot:** 2026-12-09

Every item below is something this survey **could not establish**, states **why it matters**, and defines **how to close it**. Nothing here should be presented to stakeholders as settled.

**Blocking levels:**
- **B1 — blocks Stage 2** (architecture cannot be finalised)
- **B2 — blocks first release** (feature can be built, but not promised/shipped)
- **B3 — shapes roadmap** (affects positioning/scope, not correctness)

---

## Part A — Product and scope questions (need a human decision, not a prototype)

### Q1. What does "offline" mean for Telegram? **[B1]**
Telegram sync requires network by definition. The brief lists "Telegram integration" and "offline operation without cloud AI services" together.
- **Decision needed:** confirm the intended statement is *"AI, memory, search and agent run offline; Telegram transport uses the network, and no data goes to any third-party AI service."*
- **Why it matters:** it changes marketing claims, the `INTERNET` permission story, and whether the app can ship with any network code at all.
- **Owner:** product. **Artifact:** one-sentence positioning statement.

### Q2. Is the target single-user-by-design? **[B1]**
Multi-account, multi-device, or family use changes the key hierarchy, the schema, and the sync model fundamentally (per-identity encryption keys, no cross-device sync possible by default).
- **Recommendation from research:** declare v1 single-user, single-device, no cloud sync; treat multi-device as a separate product problem (it requires an encrypted sync protocol, i.e. real cryptography work).

### Q3. Retention of raw audio: default keep or default delete? **[B1]**
Research recommends **default delete after successful processing**, opt-in retention. This is the single highest-leverage privacy decision in the product (removes most of asset A3 and a large part of the legal exposure).
- **Decision needed:** confirm, because it also determines whether the app is a "recorder" (storage-heavy, playback features) or a "memory" app (transcript-forward).

### Q4. Is "speaker identification" a promise or a nice-to-have? **[B2]**
Accuracy on real single-mic phone audio is unmeasured (Q9). If it is a headline promise, it needs a measurement gate before the UI is designed around it.
- **Options:** (a) anonymous diarization (Speaker 1/2/3, no biometrics — much lower legal exposure); (b) enrolment-based known-voice attribution only; (c) both.

### Q5. Which Telegram use is intended? **[B1]**
(a) user's own chats only, manual sync; (b) continuous background backfill; (c) channels/groups archive. (b) and (c) carry materially different ToS/policy exposure.
- **Action:** legal/policy review before design; see `SECURITY_AND_PRIVACY_REVIEW.md` §8.2.

---

## Part B — Technical unknowns requiring prototypes (spikes)

Each spike should be time-boxed and produce a **written result with numbers** — not "it worked". Suggested total: 2–3 weeks of engineering before committing the architecture.

### Spike-0 — "Four native toolchains in one APK" **[B1]**
- **Question:** can `llama.cpp` + `sherpa-onnx` + `TDLib` + `SQLCipher` coexist in one Android build, with `arm64-v8a` + `x86_64`, `minSdk` 26–29, and acceptable APK/AAB size?
- **Why:** the highest-probability source of schedule loss. Conflicting CMake versions (`sherpa-onnx` AAR is prebuilt, `llama.cpp` demo requires CMake 3.31.6 **[V]**, TDLib requires CMake 3.22.1 + OpenSSL **[V]**) and duplicated `libc++_shared`/OpenSSL symbols are the classic failure modes **[A]**.
- **Method:** single skeleton app, add one native dependency at a time, record: build time, ABI set, final native size per ABI, symbol conflicts, `libc++_shared` duplication, startup `System.loadLibrary` order.
- **Pass criteria:** all four load and run on a physical arm64 device; per-ABI native payload measured and accepted; reproducible from a clean checkout.

### Spike-1 — LLM runtime bake-off: llama.cpp vs LiteRT-LM **[B1]**
- **Question:** on the target device tiers, which engine gives acceptable prefill/decode throughput, first-token latency, and RSS for a 1–4B instruct model, and does the model-format choice (`.gguf` vs `.litertlm`) lock us in?
- **Why:** flips S1, the model manager, the tool/grammar plumbing, and possibly the whole native surface.
- **Method:** same two models where possible (e.g. a Qwen- and a Gemma-class model in both formats), same prompt set (short chat, 4k-context RAG, tool-call JSON), measure tokens/s (prefill, decode), peak RSS, thermal drift over 10 minutes, cold-start load time, and **tool-call JSON validity rate with constrained decoding**.
- **Pass criteria:** ≥15 tok/s decode on Tier A / ≥8 tok/s on Tier B **[targets to confirm]**, valid tool-call JSON ≥98 % with grammar, and no thermal shutdown in a 10-minute session.
- **Note:** if LiteRT-LM wins, the GGUF ecosystem argument disappears and the model catalogue shrinks — a product, not just engineering, consequence.

### Spike-2 — Concurrent memory envelope **[B1]**
- **Question:** can the LLM (with KV cache), the ASR session, the embedder and a vector index be co-resident in RAM on Tier B (8 GB)?
- **Method:** measure peak RSS of each; then of the realistic worst case (chat + background transcription). Test model swapping cost (chat ↔ embedder).
- **Pass criteria:** no `lowmemorykiller` kills on Tier B during a 15-minute combined session; documented peak RSS budget per subsystem.
- **Why it matters:** determines whether the pipeline must be strictly serialised (queue with model load/unload), which is a UX decision (latency vs features).

### Spike-3 — Diarization + speaker ID quality on real audio **[B2]**
- **Question:** with sherpa-onnx's ONNX pipeline (segmentation + embedding + clustering), what is diarization error rate on: (a) 2-person phone call, (b) 3-person meeting on a table, (c) noisy street recording, (d) overlapping speech? And what is speaker-verification accuracy for enrolled voices?
- **Why:** if DER is poor, "who said what" is a false promise and the timeline's people-linking is garbage-in.
- **Method:** 30–60 minutes of consented real recordings across the four conditions; score with standard DER + manual review of 20 segments per condition.
- **Pass criteria:** define now, e.g. DER < 15 % on (a) and (b); enrolment verification EER < 5 % on 10 s samples. **If it fails, reposition to enrolment-assisted attribution (Q4b).**

### Spike-4 — Vector storage: sqlite-vec NDK vs owned index vs ObjectBox **[B1]**
- **Question:** (a) does `sqlite-vec` build for Android via NDK and load into a SQLCipher build? (b) if you own the index (`hnswlib`/`USearch`), what is the realistic rebuild cost for 100k vectors at startup? (c) is ObjectBox's closed core acceptable?
- **Why:** the survey found **no** actively-maintained, Android-verified, open-source embedded vector DB with encryption — so this is a genuine build-vs-buy gap (`PROJECT_COMPARISON.md` §8).
- **Method:** index 10k / 100k / 500k synthetic 384-d vectors; measure insert, query latency (top-10), index size on disk, cold-start rebuild, memory; then test the same inside SQLCipher.
- **Pass criteria:** top-10 query < 50 ms on Tier B at 100k; rebuild < 1 s (or lazy-load acceptable); index survives process death without corruption.

### Spike-5 — Embedding quality vs cost **[B2]**
- **Question:** does a small transformer embedder (ONNX) beat `model2vec`-style static embeddings enough to justify the RAM/latency? And which model's **licence** permits shipping/download-by-default? (The latter could not be checked: HF was unreachable.)
- **Method:** 200–500 real personal queries over a synthetic but realistic personal corpus; measure recall@10 / nDCG@10 for both; measure embed throughput (sentences/s) and RAM.
- **Pass criteria:** a measurable quality gap justifies the cost; licence for the chosen model recorded in-repo.

### Spike-6 — TDLib end-to-end, including encryption semantics **[B1]**
- **Question:** build TDLib from a pinned commit, log in with a real account, sync 10k messages, and answer: what cipher/protection does the local DB use, what happens on key change, what do the logs contain, and how large is the store?
- **Why:** the "fully encrypted local data" promise currently has an unverified hole (`SECURITY_AND_PRIVACY_REVIEW.md` §6).
- **Pass criteria:** documented local-DB encryption behaviour; a key-rotation procedure (even if it is "requires re-login"); a release log configuration proven to emit no message text; store size and sync throughput measured.

### Spike-7 — Memory extraction quality with a phone-scale model **[B2]**
- **Question:** with a 1–4B model and constrained JSON extraction, what precision/recall do we get for "people, events, decisions, relationships" from real chat/transcript text?
- **Why:** this is the product's core value and its biggest quality risk. GraphRAG-grade extraction is designed for large models and generous token budgets.
- **Method:** 100 annotated items across Telegram messages and transcripts; constrained JSON schema; measure entity/relation precision & recall, plus hallucination rate over 3 prompt designs (single-pass, two-pass, tool-call-style).
- **Pass criteria:** precision ≥ 0.9 (false people in your memory graph are worse than missing ones); recall whatever is achievable with a correction UI. **If precision < 0.8, the design must shift to "suggest, user confirms".**

---

## Part C — Integration unknowns

### Q6. Does TDLib's Java interface play well with Kotlin coroutines + a long-running sync? **[B2]**
TDLib's update callbacks are thread-affine; the community wrappers found are tiny and untrusted **[V]**. Needs a designed `Flow` bridge with backpressure and a resumable sync cursor. Test: 50k-message backfill without memory growth.

### Q7. Key-loss and recovery policy **[B1]**
What happens on: Keystore invalidation, biometric enrolment change, passphrase forgotten, app uninstall, device migration? Every option is a product decision with a security trade-off (export a wrapped key? accept total loss? require an explicit user-acknowledged "recovery kit"?).
- **Research position:** total loss must be *disclosed and designed*, not discovered. An optional passphrase-derived export (Argon2id + Tink AEAD) is the least-bad middle ground. **Decision required before the DB is created, because it fixes the key hierarchy.**

### Q8. What happens to memory when the LLM changes? **[B2]**
Re-summarisation with a new/better model: do we version derived memories and allow regeneration, or freeze them? (Affects schema: `derived_by_model`, `derived_at`, `superseded_by`.)

### Q9. Background execution reality on OEM Android **[B2]**
Doze, vendor killers (Xiaomi/Huawei/Samsung/Oppo), foreground-service type enforcement, battery-optimisation exemptions: how much of "continuous capture" survives on real devices? Measure on 3–4 OEMs. Cannot be answered from documentation.

### Q10. Compose performance for a large timeline **[B3]**
Mycelia's multi-resolution timeline is D3/web **[V]**. No Android-native reference for "zoomable multi-track personal timeline at 5min/1h/1d/1w" was found. Unknown whether Compose canvas can render it smoothly on Tier B.

---

## Part D — Legal, licence, and policy (external input required)

### Q11. Model-weight licences for every default model **[B1 for release]**
Gemma-family, Qwen-family, EmbeddingGemma, Whisper-derived, pyannote segmentation — **all unverified here because Hugging Face was unreachable.** Some are gated or carry use restrictions. Each must be resolved and recorded before it can be the default download.

### Q12. Telegram ToS / `api_id` policy **[B1]**
See Q5. Architectural design cannot fix a policy prohibition.

### Q13. Recording third parties under German/EU law **[B1]**
§201 StGB + GDPR Art. 6/9, DPIA obligation, and what the app is allowed to claim in its UI. Needs counsel, not engineering.

### Q14. Is a copyleft-free product a hard requirement? **[B2]**
If yes: `rikkahub`, `ChatterUI`, `Signal-Android`, `libsignal`, `openrecall`, `karakeep`, `Telegram-FOSS` are permanently out of the code graph (they remain references). This is a process rule that must be written down and enforced by CI (licence allowlist), because accidental contamination is the realistic failure mode.

---

## Part E — Questions the brief did not ask but that change the answer

### Q15. What is the differentiator versus the shipped alternatives? **[B3]**
`google-ai-edge/gallery` (Apache-2.0, on-device chat + ASR + TTS + agent skills + on-device retrieval) **[V]** already exists and is free. `Screenpipe` owns "record everything on desktop". `rikkahub` owns "many providers on Android". The unclaimed territory the survey *did* find is: **encrypted personal memory + Telegram + consented conversation analysis, offline, in one app.** If that is the thesis, every security and memory decision in these documents is aligned with it; if the thesis is "a nicer local chat app", most of this research is over-engineering.

### Q16. What is the acceptable quality floor for the assistant? **[B3]**
A 3–4B model on a phone will produce visibly weaker extraction and reasoning than a cloud model. The product must decide whether it is "private but noticeably dumber" (and design UX around correction and confirmation), or "private for the sensitive parts, cloud for the rest" (which contradicts the brief). This is the strategic question underneath Spike-7.

### Q17. What happens at 5 years of data? **[B3]**
100k messages + 500 hours of transcripts + extracted memory: what are DB size, index size, backup time, and cold-start? Not answerable now; needs a synthetic long-horizon dataset early, because retrofitting partitioning later is expensive.

---

## Part F — Closed in this survey (so they don't get re-litigated)

| Claim | Resolution | Evidence |
|---|---|---|
| "Mycelia is an Android/local-first app" | **No.** Self-hosted Deno/TS + MongoDB + Redis + GPU Whisper server; excellent *pattern* reference, zero on-device reuse | `mycelia-tech/mycelia` README + `deno.json` **[V]** |
| "Screenpipe could be a capture component" | **No.** Screenpipe Commercial License (personal/non-profit/≤7-day eval only); desktop-only (macOS/Windows/Linux) | `LICENSE.md` + README platform table **[V]** |
| "Serenity / Sentient are relevant prior art" | **Not found.** Targeted GitHub searches returned only unrelated tiny repos | search results **[V]** |
| "TDLib's licence blocks commercial use" | **False.** BSL-1.0, permissive | `LICENSE_1_0.txt` **[V]** |
| "Kuzu is the obvious embedded graph+vector choice" | **No.** Project archived (README says so) | `README.md` + `archived: true` **[V]** |
| "mem0/letta/llama_index/LangChain can be used on-device" | **No.** Python/TS server runtimes; mem0's own README separates OSS SDK from the managed product | READMEs **[V]** |
| "llama.cpp's Android example is production-ready for our ABI matrix" | **No.** `minSdk 33`, `arm64-v8a`/`x86_64` only (`FATAL_ERROR` otherwise) | `CMakeLists.txt`, `build.gradle.kts` **[V]** |
| "sherpa-onnx is just ASR" | **No.** Ships Android demos for ASR, VAD, diarization, speaker ID, wake word, alignment, TTS | `android/README.md` **[V]** |

---

## Part G — Suggested order of work

1. **Q1–Q5 decisions** (product/legal) — a day of stakeholder time, unblocks everything.
2. **Spike-0** (build feasibility) — if this fails, the whole plan changes; do it first.
3. **Spike-6** (TDLib + encryption semantics) and **Spike-1** (runtime bake-off) in parallel.
4. **Spike-3** (diarization) and **Spike-7** (extraction quality) — these decide *what the product promises*, and are the real novelty risk.
5. **Spike-4** (vector storage) and **Spike-2/5** (memory envelope, embeddings) — optimise after the shape is fixed.
6. Re-issue `PROJECT_COMPARISON.md` with measured numbers, then write the Stage 2 architecture with evidence instead of estimates.

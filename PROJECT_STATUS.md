# PROJECT_STATUS

**Project:** Karin — fully independent, local-first Android Personal AI
**Stage:** 2 — Technical Knowledge Base & Architecture Design (**complete**)
**Date:** 2026-12-09
**Branch:** `arena/6c01bef3-karin`
**Implementation status:** **not started, by design** — the Stage 2 gate forbids implementation.

---

## 1. Where we are

| Stage | Deliverable | Status |
|---|---|---|
| 1 — Research & landscape | `research/*` (5 documents + raw API snapshot) | ✅ Complete |
| 2 — Architecture & plan | `docs/*` (13 documents + 17 ADRs) + `PROJECT_STATUS.md`, `DECISIONS.md`, `KNOWN_LIMITATIONS.md` | ✅ Complete |
| 3 — Prototype spikes | 8 spike reports with measured numbers | ⛔ Not started (gated on decisions D-020…D-024) |
| 4 — Implementation | Phased build per `docs/IMPLEMENTATION_ROADMAP.md` | ⛔ Not started |

## 2. Decisions taken in Stage 2

17 architecture decisions recorded as ADRs (`docs/ARCHITECTURE_DECISIONS/`), indexed in `DECISIONS.md`. The fixed product decisions from the brief (Kotlin, Compose, llama.cpp, 3–4B GGUF, sherpa-onnx, TDLib, Room+SQLCipher, Keystore, WorkManager, local-only) are all **carried forward as constraints** and each has a verification note — none were contradicted by Stage 1 evidence, but three needed adjustment:

1. **"Android 12 and newer"** — the named device (Huawei Pura 70) runs HarmonyOS 4.2/EMUI 14.2 whose AOSP base is **Android 12 (API 31)** `[V]`. Therefore `minSdk = 31` and `compileSdk = 35+` with **no API-33/34-only dependencies in the hot path**. Every API-level claim in these docs is evaluated twice: "does it work on API 31?" and "does it still work on API 35/36?".
2. **"Speech: sherpa-onnx or better"** — kept sherpa-onnx; the verified Android demo set (ASR/VAD/diarization/speaker-ID/wake-word/alignment) has no equal. `whisper.cpp` retained as the swappable fallback behind `AsrEngine`.
3. **"Room with SQLCipher"** — kept, with a correction: AndroidX now ships **`room3`** (the old `room` module is gone from `androidx/androidx`) `[V]`. SQLCipher integration relies on `net.zetetic.database.sqlcipher.SupportOpenHelperFactory` `[V]`; **Room 3 + SQLCipher compatibility is an explicit spike (S-02)**, not an assumption.

## 3. Verification ledger — what Stage 2 actually checked

| Claim | How it was checked | Result |
|---|---|---|
| Pura 70 AOSP base | Wikipedia HarmonyOS version history (HarmonyOS 4.2 → "Android 12/EMUI 14.2") + two independent GitHub issue reports from HarmonyOS 4.2/4.3 devices reporting API 31 | **API 31** `[V]` |
| HarmonyOS NEXT risk | Wikipedia HarmonyOS 5 + vendor/user reports | **APK support removed**; only container routes `[V]` |
| Room module renamed | `androidx/androidx` tree listing shows `room3`, `sqlite`, `sqlite-bundled`, `work`, `security` | `[V]` |
| SQLCipher Room integration point | `sqlcipher-android` git tree: `.../sqlcipher/SupportOpenHelperFactory.java` | `[V]` |
| USearch Java SDK on Android | `java/README.md`: "binds … through the FFM API … Java 25 or newer is required" | **unusable on ART** `[V]` → ADR-0007 revised |
| hnswlib Android viability | repo is header-only C++ + python bindings, no JNI | custom JNI required `[V]` |
| llama.cpp Android ABI/minSdk | `examples/llama.android` CMake + Gradle | arm64-v8a/x86_64 only, minSdk 33 in demo `[V]` |
| sherpa-onnx AAR + demos | `android/README.md`, `android/SherpaOnnxAar/README.md` | 17 demos, AAR recipe `[V]` |
| TDLib licence + Android build | `LICENSE_1_0.txt` (BSL-1.0), `example/android/README.md` | BSL-1.0, self-build `[V]` |
| Model-weight licences | Hugging Face **unreachable** from the sandbox | **still unknown** — blocks release, not design `[X]` |

## 4. Open decisions that block Stage 3

| ID | Decision | Blocks | Owner |
|---|---|---|---|
| D-020 | Confirm `minSdk = 31` / `targetSdk` policy and the HarmonyOS-NEXT stance | build config | product |
| D-021 | Raw-audio retention default (recommend: delete after processing) | schema, storage, legal | product + legal |
| D-022 | Telegram scope (own chats only vs full backfill vs channels) + ToS review | sync architecture | product + legal |
| D-023 | Key-loss policy (accept total loss vs recovery kit export) | key hierarchy | product |
| D-024 | Speaker ID promise level (anonymous diarization vs enrolled identity) | memory model, legal | product |

All five are decision-shaped, not research-shaped: Stage 1 supplied the trade-offs, someone with authority must pick.

## 5. Next action

1. Resolve D-020…D-024 (≈1 day of stakeholder time).
2. Run **S-01 (build feasibility)** first — it is the cheapest way to discover that four native toolchains cannot coexist.
3. Then S-02 (Room3+SQLCipher), S-03 (runtime bake-off), S-04 (TDLib encryption semantics) in parallel.
4. Re-issue `docs/DEPENDENCIES.md` and the affected ADRs with measured numbers before Phase 1 code starts.

## 6. Repository map

```
research/           Stage 1 evidence (landscape, comparison, evaluation, security, questions)
docs/               Stage 2 architecture set (see docs/README.md)
docs/ARCHITECTURE_DECISIONS/   17 ADRs
PROJECT_STATUS.md   this file
DECISIONS.md        decision log index (D-001…D-039)
KNOWN_LIMITATIONS.md what this product will NOT do, and why
```

No application source, no Gradle build, no model files exist in the repository. That is intentional at this gate.

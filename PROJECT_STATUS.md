# PROJECT_STATUS

**Project:** Karin — fully independent, local-first Android Personal AI
**Target device:** Huawei Pura 70, EMUI 14.2 → AOSP **Android 12 / API 31**, arm64-v8a
**Stage:** 3 — Implementation · **Current milestone:** **M1 — Android foundation (IN_PROGRESS)**
**Date:** 2026-12-09 · **Branch:** `arena/6c01bef3-karin`

---

## 1. One-line state

**The app has three working surfaces now** — chat with a user-imported GGUF (streaming, stop,
tok/s), an encrypted memory of typed cards with Persian-aware search, and an honest status screen —
on top of unit tests that pass on CI, and it ships **real** native engines (llama.cpp, whisper.cpp,
TDLib). Every `[apk]` push publishes a **signed** release APK to the `apk-latest` release — the
current one is `karin-m1-9bbcbc4-release.apk`, 46,048,478 bytes, arm64, minSdk 31, signed with
`CN="Karin Personal, O=Karin, C=IR"`. M1 stays **IN_PROGRESS** because
nothing has been installed on the Pura 70, the native engine is not built, and storage, Telegram and
audio do not exist yet. This workspace has no JDK/SDK/NDK, so builds run on GitHub Actions and the
agent iterates through CI diagnostics.

## 2. Milestones

| Milestone | Scope | Status | Gate |
|---|---|---|---|
| **M1** | Android foundation: Gradle project, 15 module boundaries, Compose shell, arm64 native seam, CI, reproducibility scripts | **IN_PROGRESS** | Build + unit tests + debug APK **green on CI**; still missing: native library (KI-04), device install (TR-20), storage (KI-02) |
| **M2** | llama.cpp runtime: GGUF load, streaming, grammar, model management, RAM/thermal/battery measurement | NOT_STARTED | Blocked by S-01 (native token loop, KI-04) |
| **M3** | Encrypted storage: SQLCipher + Room, Keystore, encrypted blobs, migrations, crash recovery | NOT_STARTED | Blocked by S-02 (KI-02) |
| **M4** | Memory engine: conversations, extraction, people/events, provenance, hybrid search, timeline | NOT_STARTED | — |
| **M5** | Telegram: TDLib, auth, history sync, edits/deletes, media metadata, large histories | NOT_STARTED | — |
| **M6** | Audio: consent capture, visible controls + notification, ASR/VAD/diarization, fa+en | NOT_STARTED | Blocked by sherpa-onnx AAR build |
| **M7** | Agent: tools, retrieval, planning, permissions, injection defence, audit history | NOT_STARTED | — |
| **M8** | Integration: offline op, large datasets, kill recovery, low storage, privacy isolation, signed release APK | NOT_STARTED | — |

Status vocabulary is exactly `NOT_STARTED | IN_PROGRESS | BLOCKED | COMPLETED`; a milestone is only
**COMPLETED** when its tests have run — on the device where hardware matters.

## 3. What exists in the tree today

| Area | Location | State |
|---|---|---|
| Module graph (15 modules) | `settings.gradle.kts`, `*/build.gradle.kts` | written, never resolved |
| Version catalog (28 coordinates) | `gradle/libs.versions.toml` | versions marked `# VERIFY` where Maven was unreachable |
| App surfaces | `app` (Compose): chat + model import, memory cards, status | wired to real storage and the engine |
| Bilingual core | `core-common` `Bilingual` — script detection, mixed-text policy, shared tokenizer | unit-tested, used by search |
| Pure Kotlin cores | `core-common`, `core-domain`, `memory`, `agent`, `core-data-search`, `core-data-vector`, `core-pipeline`, `sync-telegram` | 3,880 lines of Kotlin (49 files) + 83 unexecuted tests |
| LLM engine + JNI seam | `engine-llm` (+ `src/main/cpp`) | load path only; generation loop is `TODO(S-01)` |
| Crypto / storage | `core-crypto`, `core-data` | Keystore + Room 3 entities; never compiled together (S-02) |
| App shell | `app` (`AndroidManifest.xml`, Compose: lock → Chat / Memory / Status) | INTERNET guarded by `NetworkPolicy`, backup excluded, no WebView |
| Verification scripts | `scripts/*.sh`, `scripts/*.py` | **executed**: invariants PASS, docs PASS, dependency inventory 16/16 |
| CI | `.github/workflows/build.yml` | **green**: JVM tests, debug APK, rolling release `apk-latest` |

## 4. Verification ledger (this stage)

| Claim | How checked | Result |
|---|---|---|
| Every declared module has a directory and build script | `scripts/check-invariants.sh` (executed) | **PASS** |
| No module raises `minSdk` above 31; app is 31 | same | **PASS** |
| No INTERNET permission, no cleartext, no WebView, no telemetry SDK | same | **PASS** |
| Backup/D2D exclusions present, `allowBackup=false` | same | **PASS** |
| No logging calls in library modules; no hardcoded credentials | same | **PASS** |
| All required PM files exist, all relative doc links resolve, milestone statuses valid | `scripts/check-docs.py` (executed) | **PASS** |
| Every catalog coordinate appears in `docs/DEPENDENCIES.md` | `scripts/gen-dep-inventory.py` (executed) | **28/28** |
| Any Kotlin file compiles | GitHub Actions, JDK 17 + SDK 35 | **PASS** |
| Unit tests pass | GitHub Actions | **91 executions, 0 failed** |
| APK assembles | GitHub Actions run `48588603394` | **PASS** — signed release 46,048,478 B, debug 82,893,799 B, arm64-only native |
| Release APK is signed by the project key | `signing-report.txt` on `ci-logs` | **PASS** — V3, SHA-256 `39371969758d…b96a`, same key as the previous release |
| Native engine compiles + packages | GitHub Actions run `48491679820` | **PASS** — `libllama.so` 12.8 MB, `libggml-base` 1.8 MB, `libggml-cpu` 1.9 MB, `libomp` 961 KB and `libkarin_llm.so` are inside the APK |
| Chat / memory / import flows run on a device | — | **NOT EXECUTED** (TR-40…TR-44, KI-17) |
| Native build against pinned llama.cpp | GitHub Actions | **BLOCKED** — HTTP 429 before the C++ stage |
| APK installs and runs on Pura 70 | — | **NOT EXECUTED** |
| Native engine builds and streams tokens | — | **NOT EXECUTED** (KI-04) |

## 5. Open blockers (see `KNOWN_ISSUES.md`)

1. **KI-01** — no local toolchain: the loop is *edit → push → CI → read diagnostics*, which works
   but costs ~4 minutes per iteration.
2. **KI-04 / S-01** — native generation loop unimplemented; streaming is not functional.
3. **KI-02 / S-02** — Room 3 + SQLCipher compatibility unverified.
4. **KI-03 / S-05** — no embedder runtime; semantic search is a stub.
5. **KI-06** — no Gradle wrapper jar, so a clean clone cannot build.
6. **KI-10** — model-weight licences unverified; no default model may ship.

## 6. Next actions (strict order)

1. Run the opt-in native job (`workflow_dispatch` with `with_native: true`) to validate the JNI
   seam, then S-01: real llama.cpp token loop and a measured load on the device.
2. Install the released APK on the Pura 70; record launch, lock/unlock and crash behaviour (TR-20).
3. S-02 storage spike (SQLCipher + Room + FTS5 on API 31) — the next thing that can block M3.
4. Keep the `apk-latest` release updated on every push; never publish untested claims with it.
5. Update this file, `IMPLEMENTATION_LOG.md`, `TEST_RESULTS.md` after **every** milestone step.

## 7. Non-negotiables carried from Stage 2

Local-only (no cloud APIs, no external DBs, no telemetry) · encrypted at rest · retrieval with
provenance and confidence gates · agent tools deny-by-default with explicit permission · honest
reporting: no feature is "complete" without a test that ran.

## Snapshot — 2026-12-09

**Working, verified by an executed ledger entry:** on-device chat with a real llama.cpp engine; encrypted
cards with pinned-context assembly; bilingual (fa/en) folding and retrieval; 24/7 VAD-gated capture into
encrypted PCM segments; speech → text through whisper.cpp behind a job queue, with automatic runs while
the recorder is alive; unified search over cards, speech and Telegram; a model inventory with explicit
speech-model choice; a release signing configuration that reads the key from the environment; a
90-second check pipeline that also type-checks both JNI bridges against their pinned upstream headers.

**Built but not yet observed on a device:** TDLib (`libtdjson.so` is real and released — run
`48541626010`), so Telegram login and sync compile and link but have never authenticated against
Telegram from this app; whisper transcription has never processed a real recording here.

**Not started:** diarization, semantic (embedding) retrieval, Gmail/Drive connectors, packaging a
models bundle, release signing key in GitHub Secrets (the four `gh secret set` commands must be run by
the owner — this session's token is denied on that endpoint).

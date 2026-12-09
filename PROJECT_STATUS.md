# PROJECT_STATUS

**Project:** Karin — fully independent, local-first Android Personal AI
**Target device:** Huawei Pura 70, EMUI 14.2 → AOSP **Android 12 / API 31**, arm64-v8a
**Stage:** 3 — Implementation · **Current milestone:** **M1 — Android foundation (IN_PROGRESS)**
**Date:** 2026-12-09 · **Branch:** `arena/6c01bef3-karin`

---

## 1. One-line state

The project skeleton, module boundaries and the pure-Kotlin cores of memory/agent/retrieval exist
as source, **but nothing has been compiled, no test has been executed by a runner, and there is no
APK** — this environment has no JDK/Gradle/Android SDK/NDK and no Maven access (TR-00, KI-01).
M1 is therefore **IN_PROGRESS**, not complete.

## 2. Milestones

| Milestone | Scope | Status | Gate |
|---|---|---|---|
| **M1** | Android foundation: Gradle project, 15 module boundaries, Compose shell, arm64 native seam, CI, reproducibility scripts | **IN_PROGRESS** | Needs a first successful `gradle test` + `:app:assembleDebug` on a real toolchain (KI-01/KI-06) |
| **M2** | llama.cpp runtime: GGUF load, streaming, grammar, model management, RAM/thermal/battery measurement | NOT_STARTED | Blocked by S-01 (native token loop, KI-04) |
| **M3** | Encrypted storage: SQLCipher + Room 3, Keystore, encrypted blobs, migrations, crash recovery | NOT_STARTED | Blocked by S-02 (KI-02) |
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
| Pure Kotlin cores | `core-common`, `core-domain`, `memory`, `agent`, `core-data-search`, `core-data-vector`, `core-pipeline`, `sync-telegram` | 3,880 lines of Kotlin (49 files) + 83 unexecuted tests |
| LLM engine + JNI seam | `engine-llm` (+ `src/main/cpp`) | load path only; generation loop is `TODO(S-01)` |
| Crypto / storage | `core-crypto`, `core-data` | Keystore + Room 3 entities; never compiled together (S-02) |
| App shell | `app` (`AndroidManifest.xml`, Compose lock + status screens) | no INTERNET permission, backup excluded, no WebView |
| Verification scripts | `scripts/*.sh`, `scripts/*.py` | **executed**: invariants PASS, docs PASS, dependency inventory 28/28 |
| CI | `.github/workflows/ci.yml` | written; the Android jobs have never run |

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
| Any Kotlin file compiles | — | **NOT EXECUTED** |
| Any test passes | — | **NOT EXECUTED** |
| APK builds / installs on Pura 70 | — | **NOT EXECUTED** |

## 5. Open blockers (see `KNOWN_ISSUES.md`)

1. **KI-01** — no toolchain here: build/tests/APK impossible.
2. **KI-04 / S-01** — native generation loop unimplemented; streaming is not functional.
3. **KI-02 / S-02** — Room 3 + SQLCipher compatibility unverified.
4. **KI-03 / S-05** — no embedder runtime; semantic search is a stub.
5. **KI-06** — no Gradle wrapper jar, so a clean clone cannot build.
6. **KI-10** — model-weight licences unverified; no default model may ship.

## 6. Next actions (strict order)

1. On a toolchain machine: `scripts/verify-toolchain.sh` → generate wrapper → `gradle test`.
2. Fix first-compile errors (KI-05) without deleting tests; then `:app:assembleDebug`.
3. Run `scripts/fetch-native.sh`; complete S-01; measure load/RAM/tok-s on the device.
4. S-02 storage spike; only then mark M1 COMPLETED and start M2/M3.
5. Update this file, `IMPLEMENTATION_LOG.md`, `TEST_RESULTS.md` after **every** milestone step.

## 7. Non-negotiables carried from Stage 2

Local-only (no cloud APIs, no external DBs, no telemetry) · encrypted at rest · retrieval with
provenance and confidence gates · agent tools deny-by-default with explicit permission · honest
reporting: no feature is "complete" without a test that ran.

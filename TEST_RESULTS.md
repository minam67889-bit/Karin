# TEST_RESULTS

**Project:** Karin · **Stage:** 3 (M1 in progress) · **Date:** 2026-12-09
**Runner:** this workspace (Debian, Python 3.11, Node 22, bash) — **no JDK, no Gradle, no Android
SDK/NDK, no Maven access**.

Legend — every row carries one of:

- **EXECUTED** — actually run in this environment; output quoted.
- **NOT_EXECUTED** — test code exists, never run.
- **BLOCKED** — cannot run here for a stated reason.

> **The headline result: the Android application has never been built.** There is no APK, no
> instrumented test run, and no device measurement. Any statement in this repository that a feature
> "works" is a design statement validated by inspection, not by execution. This document exists so
> that distinction is impossible to lose.

---

## 1. Environment gate

| ID | Check | Status | Evidence |
|---|---|---|---|
| TR-00 | Can this workspace build Karin? | **BLOCKED** | `./scripts/verify-toolchain.sh --report-only` → `RESULT: NOT READY — 7 component(s) missing` (java, kotlinc, gradle, wrapper jar, SDK, NDK, cmake) |
| TR-01 | Is Maven/Google/Gradle reachable? | **BLOCKED** | `curl` to `repo1.maven.org`, `dl.google.com`, `maven.google.com`, `services.gradle.org` → HTTP 000 (proxy denies). Only the GitHub API is reachable. |

## 2. Tests that really ran

| ID | Suite | Status | Result |
|---|---|---|---|
| TR-10 | Architectural invariants (`scripts/check-invariants.sh`) | **EXECUTED** | `RESULT: PASS (9/10 tested modules present)` — 15 modules wired, no `minSdk` drift, no INTERNET permission, no cleartext, no WebView, no telemetry SDK, `allowBackup=false` + D2D exclusions present, no logging in library modules, no hardcoded credentials, native pin state consistent |
| TR-11 | Documentation integrity (`scripts/check-docs.py`) | **EXECUTED** | `RESULT: PASS — all required files present, all relative links resolve, milestones valid` (38 documents, 42 relative links) |
| TR-12 | Dependency inventory drift (`scripts/gen-dep-inventory.py` + CI check) | **EXECUTED** | `inventory: 28 coordinates`; `28 coordinates documented`, 0 missing |
| TR-13 | Settings ↔ module directory consistency | **EXECUTED** | part of TR-10: every `include(...)` has a directory and a `build.gradle.kts` |

These are the only executed tests. They verify **structure**, not behaviour.

## 3. Unit tests written, never executed

Counted by inspection of `src/test/**` (19 test files, 96 `@Test` functions). None has been
compiled, let alone run — a Kotlin test that does not compile is not a test.

| Module | Test file(s) | `@Test` count | Status | What it is meant to prove |
|---|---|---|---|---|
| `core-common` | `UlidTest`, `FarsiNormalizerTest`, `UntrustedTextTest` | 5 / 6 / 4 | **NOT_EXECUTED** | ULID ordering + alphabet; Persian yeh/kaf/digits/ZWNJ normalisation; control-character policy |
| `core-domain` | `MemoryItemTest` | 5 | **NOT_EXECUTED** | invalid `MemoryItem` unrepresentable; INFERRED needs a model id; confidence bound; display-band escalation |
| `memory` | `ExtractionValidatorTest`, `ConsolidatorTest`, `ContextAssemblerTest` | 7 / 6 / 4 | **NOT_EXECUTED** | hallucinated quotes rejected; relative dates rejected; user assertion never overwritten; conflicts surfaced; token budget and `<data>` fencing respected; `citedIds` returned |
| `agent` | `AgentSecurityTest` | 13 | **NOT_EXECUTED** | unknown/disabled tool refused; scope violation; missing capability; extra args; confirm deny/approve; injection-like text stays data; circuit breaker; per-turn limit; expiry; args digested not stored |
| `core-data-search` | `HybridSearchTest` | 8 | **NOT_EXECUTED** | RRF prefers items in both arms; FTS operator injection neutered; LIKE escaping |
| `core-data-vector` | `BruteForceVectorIndexTest` | 5 | **NOT_EXECUTED** | nearest-neighbour ordering; dimension mismatch is an error; model change invalidates index |
| `core-pipeline` | `JobJournalTest` | 7 | **NOT_EXECUTED** | idempotent enqueue; priority claim; no double claim; retry honoured; interrupted jobs reconciled |
| `sync-telegram` | `SyncPlannerTest` | 7 | **NOT_EXECUTED** | recent-slice-first ordering; backfill gating; FLOOD_WAIT; error breaker; capped backoff |
| `engine-llm` | `GrammarAndManifestTest` | 7 | **NOT_EXECUTED** | grammar enumerates only known tools/args; unsigned or tampered manifest rejected; hardware tiers |

**Caveat:** these suites are assertions-by-inspection. Expect the first real `gradle test` to fail
on compile errors (see `KNOWN_ISSUES.md` KI-05) before it can fail on assertions.

## 4. Device / hardware tests (Pura 70, EMUI 14.2, API 31)

| ID | Area | Status | Why |
|---|---|---|---|
| TR-20 | Install + launch (API 31, arm64) | **BLOCKED** | no APK, no device attached |
| TR-21 | GGUF load, time-to-first-token, tok/s, RSS | **BLOCKED** | native library not built (S-01) |
| TR-22 | Thermal / battery during 10 min generation | **BLOCKED** | needs device |
| TR-23 | SQLCipher open, FTS5 availability, migration, process-kill recovery | **BLOCKED** | Room 3 + SQLCipher never compiled (S-02) |
| TR-24 | Persian + English retrieval quality (precision ≥ 0.90, citation validity ≥ 0.95) | **BLOCKED** | needs an embedder and a corpus |
| TR-25 | Telegram auth/sync against a real account | **BLOCKED** | TDLib not built, no account authorised |
| TR-26 | Audio capture, ASR (fa/en), VAD, diarization (DER ≤ 0.25) | **BLOCKED** | sherpa-onnx AAR not built |
| TR-27 | Network isolation proof (no egress except TDLib/downloader) | **BLOCKED** | needs a running app; static posture checked in TR-10 only |
| TR-28 | Release APK signing + install | **BLOCKED** | no APK |

## 5. What would change this document

A machine with JDK 17, Android SDK 36, NDK 27, CMake and network access, plus the device. Then, in
order: `scripts/verify-toolchain.sh` → `gradle test` → `gradle :app:assembleDebug` →
`scripts/fetch-native.sh` + `gradle :engine-llm:assembleDebug` → S-01/S-02 spikes → device runs.
Until then this file must not contain the word PASS for anything except TR-10…TR-13.

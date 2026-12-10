# TEST_RESULTS

**Project:** Karin · **Stage:** 3 (M1) · **Date:** 2026-12-09
**Where things run:** unit tests and the APK build run on **GitHub Actions** (ubuntu-24.04,
JDK 17, Gradle 8.11.1, SDK 35). The agent's own workspace has no JDK/SDK, so it cannot run them
locally — it triggers CI and reads the result.
**Device:** still untested. No Pura 70 has run this APK.

Legend: **EXECUTED** — a real runner, real output quoted. **NOT_EXECUTED** · **BLOCKED**.

---

## 1. Headline

| Result | Value | Evidence |
|---|---|---|
| Unit tests | **91 executions, 0 failed, 0 skipped** (84 distinct tests; `engine-llm`'s 7 run in both debug and release variants) | CI run on `77a72c0`, comment on issue #1 |
| Debug APK | **built and published on every push**, 25,170,508 bytes | release `apk-latest` (single asset, replaced each run) |
| Native engine | **stub compiles and packages** (306 KB `libkarin_llm.so`, arm64-v8a); compiling against the real llama.cpp **has not succeeded** — every attempt died on Maven Central HTTP 429 before the C++ stage | TR-33, KI-04 |
| Device verification | **none** | TR-20…TR-28 all BLOCKED |

## 2. Suites, by module (all EXECUTED on CI)

| Module | Tests | What it proves |
|---|---|---|
| `core-common` | 14 | ULID ordering/alphabet/round-trip, Persian yeh-kaf/digits/ZWNJ/diacritics normalisation, untrusted-text policy |
| `core-domain` | 5 | invalid `MemoryItem` unrepresentable, INFERRED needs a model id, confidence bound, display-band escalation, content-hash stability |
| `memory` | 17 | hallucinated quotes rejected, unknown sources rejected, relative dates rejected, confidence recomputed ≤0.95, user assertion beats inference, same-claim-different-date is a conflict, token budget and `<data>` fencing, `citedIds` |
| `agent` | 14 | unknown tool, disabled destructive tool, scope violation, unknown-chat semantic refusal, missing grant, extra args, confirm deny/approve, injection-like text stays data, circuit breaker, per-turn limit, agent disabled, expired grant, args digested |
| `core-data-search` | 8 | RRF prefers dual-arm hits, scale invariance, FTS operator injection neutered, LIKE escaping |
| `core-data-vector` | 5 | nearest neighbour ordering, dimension mismatch is an error, model change invalidates |
| `core-pipeline` | 7 | idempotent enqueue, priority claim, no double claim, retry honoured, interrupted-job reconciliation, terminal failure |
| `sync-telegram` | 7 | recent-slice-first, backfill gating, FLOOD_WAIT, error breaker, capped backoff, empty account |
| `engine-llm` | 7 (×2 variants) | grammar enumerates only known tools/args, unsigned/tampered manifest rejected, hardware tiers |

## 3. Tests that caught real defects

These failed on first execution and are why the suite exists:

| Test | Failure | Fix |
|---|---|---|
| `JobJournalTest.enqueue is idempotent…` | two different ULIDs returned | the idempotency index was keyed by id instead of `stage|target|version` |
| `ConsolidatorTest.different dates … are a conflict` | got `Merge` | the equivalence branch returned before the contradiction check |
| `AgentSecurityTest.scope violation…` | got `SEMANTIC` | fixture asked for a chat the app had never seen; the test now uses a known-but-ungranted chat, and a new test covers unknown ids |
| `AgentSecurityTest.repeated denials open the circuit…` | breaker never opened | the `NeedsGrant` path recorded an audit row but skipped the denial counter |

## 4. Structural checks (this workspace, no toolchain)

| ID | Check | Status | Result |
|---|---|---|---|
| TR-10 | `scripts/check-invariants.sh` | **EXECUTED** | PASS — 15 modules wired, no `minSdk` drift, single `compileSdk`, no cleartext, no WebView, no telemetry SDK, backup/D2D excluded, no logging in libraries, no credentials, INTERNET guarded by `NetworkPolicy`, no `VERIFY` coordinates left |
| TR-11 | `scripts/check-docs.py` | **EXECUTED** | PASS — required files present, all relative links resolve, milestone statuses valid |
| TR-12 | dependency inventory drift | **EXECUTED** | 16 coordinates, all documented |

## 4b. Native build (opt-in, `[native]` in the commit message)

| ID | Check | Status | Result |
|---|---|---|---|
| TR-33 | `gradle :engine-llm:assembleDebug -Pkarin.native=true` | **EXECUTED** | **Stub path PASS**: CMake prints `karin_llm: llama.cpp not found — building stub`, and `libkarin_llm.so` (306,288 bytes stripped) is packaged for `arm64-v8a` only. **Real path NOT EXECUTED**: the pinned llama.cpp is cloned, but Gradle cannot resolve its plugin classpath on CI (`429 Too Many Requests` from Maven Central), so no C++ translation unit has ever been compiled. |
| TR-34 | APK contains only arm64 libraries | **EXECUTED** (CI step) | PASS — the workflow fails if `lib/(x86|x86_64|armeabi-v7a)/` appears |

Also found and fixed by running it: the CMake path had one `..` too many, so `native/llama` was
never found and the stub was silently chosen every time. `CMakeLists.txt` now prints the resolved
path, so the next attempt cannot lie about which source it built.

## 4c. Device-only claims added in M1.12 (all currently unverified)

| ID | Claim the UI makes | Status |
|---|---|---|
| TR-40 | A GGUF can be imported from storage, hashed, listed and loaded | **BLOCKED** — needs a device and a real model file |
| TR-41 | Tokens stream into the chat bubble and Stop actually stops them | **BLOCKED** — native inference never executed |
| TR-42 | Persian text survives tokenization/streaming without broken glyphs | **BLOCKED** — the UTF-8 boundary logic is only inspected, never run |
| TR-43 | Cards survive a process kill and stay decryptable | **BLOCKED** — needs the device |
| TR-44 | Models above RAM are rejected with a clear message instead of an OOM | **BLOCKED** — `HardwareFit` is unit-tested, the device path is not |

Rules unchanged: these become PASS only with a runner and a device, and until then the release notes
must not imply otherwise.

## 4d. Executed after the chat/memory slice (run `48491679820`, commit `caf4a96`)

| What actually ran | Where | Result |
|---|---|---|
| Structural invariants | Actions, 10 checks | **PASS** |
| 91 JVM unit tests on the new chat/memory/prompt code | Actions, Gradle `test` | **PASS** |
| NDK 27 + CMake configure of `jni_bridge.cpp` against the pinned llama.h | Actions | **PASS** after fixing `use_mmap` → `LLAMA_LOAD_MODE_MMAP` |
| Link + package: `libllama.so`, `libggml{,-base,-cpu}.so`, `libomp.so`, `libkarin_llm.so` | Actions, verified inside `app-debug.apk` | **PASS** |
| Whole app compiles (all Kotlin modules, Compose screens) | Actions | **PASS** after fixing one import (`Modifier.weight` was pulled in from an internal symbol) |
| APK assembled and published | `apk-latest` release | **PASS** — `karin-m1-caf4a96-debug.apk`, 43,144,308 B |

What still did **not** run: any inference. Compiling `jni_bridge.cpp` proves the code is *valid C++
against the real API*; it does not prove a token ever comes out of it. TR-41 stays BLOCKED.

## 4e. Bilingual retrieval (D-062) — unit-tested

| ID | Claim | Status |
|---|---|---|
| TR-45 | A mixed `Persian + English` query is tokenised into one AND expression with folded terms, and punctuation never becomes an operator | **PASS** — run `48496378918`, `BilingualTest` (7 cases) + `FtsQueryBuilder` cases |
| TR-46 | A mixed utterance is tagged `null`, never guessed as `fa` or `en` | **PASS** for the text layer (run `48496378918`); the same decision on *speech* is BLOCKED until an ASR exists |

## 4f. Capture (D-066) — VAD is unit-tested, the microphone is not

| ID | Claim | Status |
|---|---|---|
| TR-47 | Speech surrounded by silence produces exactly one segment with a `SILENCE` boundary; a monologue is cut at the maximum length and resumes; steady fan noise never opens a segment; a 30 ms door slam is reported but too short to keep | **PASS in CI** (`EnergyVadTest`, 4 cases) |
| TR-48 | `AudioRecord` opens at 16 kHz mono on the Pura 70, survives 8 h of capture, and the notification stays visible | **BLOCKED** — needs the device |

## 4g. Processing + Telegram protocol (run with the M1.16 commit)

| ID | Claim | Status |
|---|---|---|
| TR-49 | A job with no handler fails once with `NO_HANDLER` and is never retried; a throwing handler retries with backoff and then fails terminally | **PASS in CI** (`JobRunnerTest`, 4 cases) |
| TR-50 | A wrong login code keeps TDLib at the code step; `READY` clears the error; request builders survive a quote/backslash in a phone number | **PASS in CI** (`TelegramProtocolTest`, 11 cases) |
| TR-51 | libtdjson.so is linked and a real Telegram login works on the phone | **BLOCKED** — the TDLib build itself is not green (KI-24) |

## 5. Where this environment stands

| ID | Check | Status |
|---|---|---|
| TR-00 | Local toolchain (JDK/Gradle/SDK/NDK/CMake/Maven) | **BLOCKED** — `verify-toolchain.sh` reports 7 missing components. Compilation happens on CI instead. |
| TR-01 | Maven/Google repositories reachable locally | **BLOCKED** (000). Coordinate metadata *was* verified through the web tools (D-050). |

## 6. Device / hardware tests — all blocked

| ID | Area | Status |
|---|---|---|
| TR-20 | Install + launch on Pura 70 (API 31, arm64) | **BLOCKED** — APK exists; no device attached |
| TR-21 | GGUF load, time-to-first-token, tok/s, RSS | **BLOCKED** — native engine not built (KI-04) |
| TR-22 | Thermal/battery during 10 min generation | **BLOCKED** |
| TR-23 | SQLCipher open, FTS5, migration, process-kill recovery | **BLOCKED** — storage not implemented (KI-02) |
| TR-24 | Retrieval quality (precision ≥0.90, citation validity ≥0.95, recall@10 ≥0.80) | **BLOCKED** — no semantic embedder (KI-03) |
| TR-25 | Telegram auth/sync against a real account | **BLOCKED** — TDLib not built |
| TR-26 | Audio capture, ASR (fa/en), VAD, diarization (DER ≤0.25) | **BLOCKED** — sherpa-onnx AAR not built |
| TR-27 | Network isolation proof on device | **BLOCKED** — static posture only |
| TR-28 | Release signing + install | **BLOCKED** — debug APK only; signing keys are an M8 deliverable |

## 7. Rules this document imposes

1. A row may say PASS only if a runner produced output that says so.
2. "The APK builds" is not "the feature works": every feature row above needs its own executed test
   on the device before its milestone can be marked COMPLETED.
3. When a test fails, it gets fixed or the claim it supported is withdrawn — never deleted.

## Static verification of the JNI bridges (no device, no NDK)

`scripts/check-jni.sh` was executed in the development environment against the headers of the pinned
upstream commits (whisper.cpp `96ec4d9823e9d0211944172da35f9f29134af990`, TDLib `v1.8.71`) with
`g++-13 -std=c++17 -fsyntax-only -Wall -Wextra`:

| Translation unit | `KARIN_*_REAL=1` (real path) | `KARIN_*_REAL=0` (stub path) |
|---|---|---|
| `engine-speech/src/main/cpp/whisper_jni.cpp` | ok, no warnings | ok |
| `app/src/main/cpp/td_json_jni.cpp` | ok, no warnings | ok |

What this proves: the `whisper_full_params` fields used (`strategy`, `n_threads`, `language`,
`initial_prompt`, `no_context`, `print_*`, `single_segment`) and the `whisper_full_*` accessors exist
with the types the code assumes, and the `td_json_client_*` signatures match.
What it does **not** prove: linking, model loading, transcription quality. Those need the APK job.

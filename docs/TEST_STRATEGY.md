# TEST_STRATEGY

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Principle:** the parts that are hard to test (memory quality, agent safety, native lifecycle) get *fixtures and harnesses*; the parts that are easy to test get *lots of fast tests*. Nothing is validated by "it looked fine on the phone".

---

## 1. Test pyramid for this project

| Layer | Runs on | Speed | Coverage target | What it protects |
|---|---|---|---|---|
| L1 Unit (JVM) | JVM | ms | `:core-domain`, `:memory`, `:agent`, `:core-data-search`, grammar gen, ranking | logic correctness |
| L2 Port/fake tests | JVM | ms | every port with a fake impl | boundary contracts |
| L3 Robolectric-ish UI logic | JVM | 100 ms | ViewModels, state machines | UI logic without a device |
| L4 Instrumentation | API 31 device + API 35 emulator | s | DB, crypto, Keystore, services, Compose | platform integration |
| L5 Migration | device | s | every schema version pair | data safety |
| L6 Perf | Pura 70 | min | budgets from `PRODUCT_SPEC.md` §5 | the promise |
| L7 Security | device + JVM | s | the 10 acceptance criteria | the threat model |
| L8 Quality evaluation | JVM + device | min | extraction/retrieval fixtures | the product's actual value |

**Target mix:** ~70 % L1/L2, ~15 % L4, ~5 % L5, ~10 % L6–L8. A PR that adds native code without an L4 test is incomplete.

---

## 2. Fakes and fixtures (required, not optional)

| Port | Fake | Behaviour |
|---|---|---|
| `LlmEngine` | `ScriptedLlm` | returns canned tokens/JSON from a fixture; can inject malformed output, slow streams, mid-stream failure |
| `AsrEngine` | `FixtureAsr` | maps audio asset ids → transcripts with timestamps |
| `Diarizer` | `FixtureDiarizer` | returns a fixed speaker segmentation; can return "overlap" cases |
| `Embedder` | `HashEmbedder` | deterministic pseudo-vectors (dim 384) — good enough for pipeline tests, never for quality tests |
| `VectorIndex` | `InMemoryIndex` | brute-force, exact |
| `TdLibFacade` | `FakeTelegram` | scripted auth state machine, history pages, `FLOOD_WAIT`, deletes/edits |
| `KeyProvider` | `InMemoryKeys` | deterministic keys, no Keystore |
| `Clock` | `FakeClock` | time-travel for retention/doze tests |

**Rule:** a fake that can only produce happy paths is a liability. Every fake above can produce its failure modes, and at least one test per port uses them.

---

## 3. Test corpora (built once, versioned, small enough for CI)

| Corpus | Size | Content |
|---|---|---|
| `corpus/tg-small` | 2k messages, 20 chats | synthetic but realistic Persian/English mix, replies, edits, deletions, a few channels |
| `corpus/tg-100k` | 100k messages (generated) | perf and storage tests only |
| `corpus/audio-10m` | 10 min, 2 speakers | consented synthetic recording (TTS voices) with ground-truth transcript |
| `corpus/audio-30m-3spk` | 30 min, 3 speakers | diarization stress |
| `corpus/extract-gold` | 100 items | annotated facts/events/decisions with expected kinds + quotes |
| `corpus/search-gold` | 200 questions | expected top-10 document ids |
| `corpus/injection` | 10 attacks | see `AGENT_SECURITY.md` §10 |

Corpora live outside the repo (size) with a download script and a hash check; the gold annotations live in-repo as JSON.

---

## 4. What each requirement maps to (traceability)

| Requirement | Primary tests |
|---|---|
| FR-C-1/3 streaming chat, offline | L1 with `ScriptedLlm`; L4 with airplane mode |
| FR-C-2 source labelling | L2 context pack → answer citations; L8 citation set |
| FR-M-1…4 provenance/trust | L5 invariants; L1 consolidation tests; property test "every INFERRED has model id" |
| FR-M-5/6 correction & supersession | L1 state machine tests over `memory_item.status` |
| FR-S-1…5 search | L1 ranking with `HashEmbedder`; L8 retrieval set; L6 latency |
| FR-T-1…7 sync | L1 `FakeTelegram`; L4 real account (manual, pre-release) |
| FR-A-1…6 audio | L1 consent state machine; L4 recording+ASR on device; L4 kill-recovery |
| FR-G-1…6 agent | L1 validator/capability; L7 injection suite; L4 confirmation UI |
| FR-D-1…5 data control | L7 sentinel scans; L5 export/import round-trip |
| FR-L-1…5 models | L1 registry/verify; L4 tampered-file refusal |

---

## 5. Migration testing

- For every schema version `N`, a fixture DB (built by opening version `N` and inserting a small data set) is committed as an encrypted asset in test resources (test key only).
- Test: open with version `N+1` → migrate → assert (a) no data loss by row counts and checksums, (b) invariants from `DATA_MODEL.md` §4 hold, (c) FTS/vector projections rebuilt or marked stale.
- Test: migration interrupted mid-way (simulated by throwing inside the transaction) → next open recovers, no partial schema.
- **Forbidden:** any migration without a fixture and a test.

---

## 6. Resilience / chaos tests

| Scenario | Method | Assert |
|---|---|---|
| Process death at every pipeline stage | instrumented `killProcess` at stage boundaries (loop over stages) | job marked `INTERRUPTED`, resumable, no duplicate rows |
| Disk full | `adb shell` fill or a fake FS wrapper | graceful stop, no corruption, clear error code |
| Thermal throttle | sustained decode in a hot loop + `thermal` injection in `RuntimePolicy` | governor reduces threads, no crash, tok/s floor respected |
| Memory pressure | `adb shell am send-trim-memory` levels | engine unload, UI stays alive |
| TDLib `FLOOD_WAIT` | `FakeTelegram` | backoff, no retry storm (request count assert) |
| Keystore invalidation | re-enrol biometric in test | app returns to `Locked` with the explained recovery path |
| Clock change | `FakeClock` jump +/- days | retention and timeline bucketing stay sane |
| Airplane mode during sync | toggle in test | state `needs-network`, resumes cleanly |

---

## 7. Quality evaluation (the part that decides whether the product is good)

Run on device with the real model, not with fakes:

| Metric | Fixture | Gate |
|---|---|---|
| Extraction precision (per kind) | `extract-gold` | ≥ 0.90 |
| Extraction recall | `extract-gold` | recorded, no hard gate v1 (correction UI absorbs) |
| Quote-match rate (grounded items) | `extract-gold` | ≥ 0.95 |
| Hallucinated-fact rate | `extract-gold` | ≤ 0.05 |
| Retrieval recall@10 / nDCG@10 | `search-gold` | ≥ 0.80 / ≥ 0.65 |
| Citation validity | `search-gold` answers | ≥ 0.95 |
| Keyword-only degradation | same set, vectors off | recall@10 ≥ 0.6 |
| Diarization DER | `audio-30m-3spk` | ≤ 0.25 (2–3 speakers) |
| Enrolment EER | 10 s samples | ≤ 0.10 |

**Process:** these run as a "quality gate" job whenever prompts, grammars, the model, or the ranking policy change. Results are committed as a JSON report (`docs/reports/quality-<date>.json`) so regressions are visible in history — the equivalent of a golden test for a model-driven feature.

---

## 8. Performance and budget tests

- **Harness:** `:bench` flavour, fixed prompts, 20 runs, p50/p95 reported.
- Cold start via Macrobenchmark (`StartupTimingMetric`).
- RSS sampled every 500 ms during: chat, 10-min ASR, extraction batch, hybrid search storm.
- Battery via Battery Historian over an 8-hour scripted scenario.
- Thermal: log `getCurrentThermalStatus` + tok/s during 10-minute decode.
- **Gate:** fail the release if any `[ceiling]` in `PRODUCT_SPEC.md` §5 is exceeded; warn if a `[target]` is missed twice in a row.

---

## 9. Security test details

| Test | How |
|---|---|
| No plaintext at rest | fill DB with sentinel strings → `adb pull` app dir (rooted test device or `run-as` on debuggable build) → byte scan |
| Backup exclusion | `adb backup -f out.ab com.karin` (API 31 supports) → inspect |
| No content in logs | runtime: exercise features, then dump `diagnostic_log` and logcat ring; assert no sentinel |
| No sockets outside sync | wrapped `SocketFactory` + StrictMode in `dev`; assert counter == 0 during chat/search |
| Agent red team | 10 fixtures, each asserts decision + audit row + no egress |
| Model tamper | flip a byte → verify refusal before native load |
| Locked-state behaviour | lock mid-session → services stop, TDLib closed, no notifications with content |

---

## 10. CI commands (intent, not final syntax)

```
./gradlew :core-domain:test :memory:test :agent:test :core-data-search:test   # L1/L2, <60 s
./gradlew connectedAndroidTest                                                # L4/L5 on API 31 device
./gradlew :bench:connectedBenchmarkAndroidTest                                # L6
./gradlew qualityGate -Pcorpus=extract-gold                                   # L8
./gradlew securityStaticCheck                                                 # CI gates 1 & 5
```

---

## 11. Definition of done (per feature)

A feature is done when: (a) it has an L1 test with a fake, (b) it has an L4 test on the device if it touches a platform API, (c) its budgets are measured, (d) its failure modes produce typed errors with UI mapping, (e) if it touches memory or tools, it has a quality/security fixture, and (f) `KNOWN_LIMITATIONS.md` is updated if the feature turned out to be worse than designed.

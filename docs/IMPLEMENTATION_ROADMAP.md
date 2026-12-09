# IMPLEMENTATION_ROADMAP

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Rule:** no phase starts before its gate is green. Gates are evidence (numbers, test results), not opinions.
**Estimates** assume one experienced Android engineer full-time; they are ranges, not commitments, and exclude the legal/policy lead time that runs in parallel.

---

## 0. Phase map

```
S  Spikes (2–3 weeks)  ──▶  P0 Foundations  ──▶  P1 Data & crypto  ──▶  P2 Chat
                                                  │
                       P3 Telegram sync ◀─────────┘
                              │
                       P4 Memory & search  ──▶  P5 Audio  ──▶  P6 Agent  ──▶  P7 Hardening & release
```

Rationale for the order: **crypto → chat → sync → memory → audio → agent**. Each phase produces a usable app (never a 6-month void), and each later phase depends only on interfaces defined in the phases before it. Audio is deliberately *after* memory, because a transcript with nothing to do with it is a demo, not a product.

---

## 1. Phase S — Spikes (gate for everything)

| ID | Spike | Deliverable | Exit criterion | Est. |
|---|---|---|---|---|
| **S-01** | Four native toolchains in one build | skeleton app with llama.cpp + sherpa-onnx + TDLib + SQLCipher | builds from clean checkout; all four load on Pura 70; native size per ABI measured; no duplicate ORT/libc++ | 3–5 d |
| **S-02** | Room 3 + SQLCipher + FTS5 + vector strategy | DB module + vector index JNI prototype | FTS5 present; open/migrate/rekey OK; 100k-row search p95 ≤ 200 ms; hnswlib vs sqlite-vec vs ObjectBox measured | 4–6 d |
| **S-03** | LLM runtime bake-off (llama.cpp vs LiteRT-LM) | bench report on 3B/4B Q4 | tok/s, first-token, RSS, thermal, grammar cost, `minSdk 31` verified | 4–6 d |
| **S-04** | TDLib build + encryption semantics | pinned AAR + findings | history paging works; local-DB cipher documented; log output contains no message text | 3–4 d |
| **S-05** | Embedding model choice | quality/cost report | recall@10 gap justifies cost; licence recorded | 2–3 d |
| **S-06** | ASR + diarization quality | DER/EER report on 3 real conditions | gates in `AUDIO_PIPELINE.md` §9 or the feature is repositioned | 4–5 d |
| **S-07** | Perf/battery harness | repeatable bench app | cold start, tok/s, RSS, battery script automated | 3 d |
| **S-08** | Agent red-team harness | 10 fixtures automated | every fixture asserts deny + audit + no egress | 2 d |

**Gate S→P0:** S-01, S-02, S-03, S-04 green; ADRs 0002/0006/0007/0008 updated with measured numbers; `DEPENDENCIES.md` re-issued with exact pins.

---

## 2. Phase P0 — Foundations (1.5–2 weeks)

**Goal:** an app that starts, locks, unlocks, stores something encrypted, and has the module graph and CI in place.

| Deliverable | Detail |
|---|---|
| Module skeleton | graph from `MODULE_BOUNDARIES.md`; CI module-graph check; explicit-API mode |
| `:core-crypto` | Keystore KEK, DEK wrap/unwrap, biometric + passphrase unlock, lock-on-background |
| `:core-data` | Room 3 + SQLCipher, schema v1 (`DATA_MODEL.md` §3 minus audio/agent tables), migrations harness |
| `:core-common` | `KarinError`, `UntrustedText`, ULID, clock abstraction, Farsi normaliser |
| `:core-platform` | FGS controllers, thermal/battery monitor, reliability-setup UI |
| App shell | single activity, nav, locked screen, settings skeleton, data-map stub |
| CI | gates 1–5 of `BUILD_AND_RELEASE.md` §5 |
| Logging | `diagnostic_log` with stable codes + redaction; no `Log` in release |

**Exit:** DB opens/close under lock/unlock; kill -9 during write loses nothing; `adb backup` empty; sentinel scan clean; CI green from empty checkout.

---

## 3. Phase P1 — Data & crypto hardening (1 week)

- Schema v2: `search_doc` + `search_fts`, `job`, `model_registry`, `consent_record`.
- Migration fixtures for v1→v2; purge/GC jobs (`PURGE`, trim).
- Export/import `.karin` v1 (encrypted, Argon2id/PBKDF2) + round-trip test.
- Secure-delete + "forget everything" (DB recreate with new key).
- Data-map screen wired to real counts.

**Exit:** export → wipe → import reproduces every row and provenance link; purge test passes byte scan; migration tests green.

---

## 4. Phase P2 — Chat with a local model (2–3 weeks)

- `:engine-llm` with llama.cpp JNI, model registry, signed manifest, downloader (resumable, hash-verified), storage dashboard.
- Prompt assembly, `TemplateRenderer`, `SchemaToGbnf`, token accounting, `RuntimeGovernor`, engine lease (INTERACTIVE/BATCH).
- Chat UI: streaming, cancel, regenerate, model picker (hardware-fit policy), empty states, "no model installed" path.
- First quality baseline with a fixed prompt set (no memory yet).

**Exit:** 3B model runs at ≥8 tok/s on the device; grammar JSON works; app usable with zero models; RSS within budget; tampered model refused.

---

## 5. Phase P3 — Telegram sync (2–3 weeks, **legal review in parallel**)

- `:native-tdlib` CI artefact; `:sync-telegram` with auth state machine, session key from `:core-crypto`.
- Backfill (recent-slice first, then deep), incremental updates, edits/deletes, `FLOOD_WAIT` handling, per-chat AI toggle, sync status UI, logout/wipe.
- Ingest path: `message` + `search_doc` (FTS usable immediately), job rows for later extraction.
- Reliability-setup flow for Huawei power management.

**Exit:** 10k-message fixture account synced, resumable at 3 kill points, duplicate-free; keyword search over messages works; logout wipe verified; no TDLib object escapes the module.

---

## 6. Phase P4 — Memory & search (3–4 weeks)

- `:memory` extraction pipeline (constrained JSON), validation, quote-matching, confidence model.
- Consolidation: dedupe, supersession, conflicts → `NEEDS_REVIEW`, person resolution/merge.
- `:engine-embed` + `:core-data-vector` integration; hybrid ranking (RRF); context assembly with `<data>` fencing and citation ids.
- Chat now RAG-grounded; source chips; "why did you say that" view.
- People pages, timeline (canvas renderer), open-promises view.
- Quality gate harness wired to `extract-gold` / `search-gold`.

**Exit:** extraction precision ≥ 0.90, citation validity ≥ 0.95, retrieval recall@10 ≥ 0.80, search p95 ≤ 200 ms at 100k items, keyword-only degradation works.

---

## 7. Phase P5 — Audio (2–3 weeks)

- `:engine-speech` (sherpa-onnx AAR), VAD, two-pass ASR, batch diarization, speaker enrolment + attribution proposals.
- Consent state machine + recording FGS + persistent indicator + third-party attestation UI.
- Encrypted blob store (Tink streaming), retention default = delete, purge.
- Session recovery, transcripts UI, per-speaker editing, summaries.
- Battery/thermal budgets measured.

**Exit:** `AUDIO_PIPELINE.md` §9 checklist; 1 h mixed session ≤ 7 % battery; DER within gate or feature repositioned with `KNOWN_LIMITATIONS.md` updated.

---

## 8. Phase P6 — Agent (1.5–2 weeks)

- Tool registry (8 tools), `ArgValidator`, `CapabilityGate`, confirmation UX showing exact effects, rate limits, circuit breakers.
- Audit viewer + export; global kill switch; per-tool toggles.
- Red-team suite in CI (S-08 harness).
- Tool-call grammar per tool; denial feedback loop into the model.

**Exit:** all 10 injection fixtures pass; no tool executes without an in-scope grant; audit complete and user-visible.

---

## 9. Phase P7 — Hardening & release (2 weeks)

- Full perf gate on device (all `[ceiling]`s), battery script, thermal log.
- Security acceptance criteria (`THREAT_MODEL.md` §7) all green.
- Migrations v1→vN chain test; export/import; upgrade notes.
- R8/profile tuning, APK size final, SBOM, signing, checksums, release notes, `KNOWN_LIMITATIONS.md` final pass.
- Accessibility + RTL (fa) pass; empty/error state audit; localisation completeness.

**Exit:** release checklist (`BUILD_AND_RELEASE.md` §8) complete; a second person can install, sync, chat, search, record and export without help.

---

## 10. Dependency graph of phases (what can parallelise)

| Parallel-safe | Must be serial |
|---|---|
| S-02 ∥ S-03 ∥ S-04 ∥ S-06 | S-01 before any native work |
| P3 (sync) ∥ P2 late half (model manager UI) | P4 needs P3's raw messages *and* P2's engine |
| P5 (audio) ∥ P6 (agent) after P4 | P7 last |
| Legal review ∥ P3 | nothing legal-dependent ships before review |

---

## 11. Risk register (schedule-threatening)

| Risk | Prob. | Impact | Mitigation | Trigger to act |
|---|---|---|---|---|
| S-01 fails (native conflicts / size) | M | H | drop `x86_64` from release, isolate one engine per build flavour, downgrade sherpa AAR | build time > 20 min or APK > 140 MB |
| S-03: 4B too slow/heavy on Kirin 9010 | M | M | ship 3B as default, 4B as opt-in with warnings | < 8 tok/s or > 3.0 GB RSS |
| S-02: FTS5 missing / Room 3 incompatible | M | H | SQLDelight + custom FTS check; `LIKE` fallback | any blocker at S-02 day 3 |
| S-04: TDLib encryption weaker than assumed | M | H | conservative wording, consider full-disk-independent re-encryption of message text | test 7 in `TELEGRAM_INTEGRATION.md` §9 fails |
| S-06: diarization unusable | M | M | reposition to enrolment-only attribution; drop anonymous clustering | DER > 0.35 |
| Extraction precision < 0.90 | M | H | prompt iteration, two-pass extraction, raise threshold to "suggest, user confirms" | 2 failed quality gates |
| Telegram policy blocks automation | L–M | H | ship manual-import path (user-initiated export) instead of daemon sync | legal says no |
| Single-engineer bus factor | H | H | this documentation set + ADRs; every phase leaves a runnable app | — |

---

## 12. What "done" means for the whole project

The app is released when all six success criteria in `PRODUCT_SPEC.md` §7 hold on the physical Pura 70, and `KNOWN_LIMITATIONS.md` contains no item marked "undisclosed". A limitation the user discovers themselves is a bug; a limitation written down is a product decision.

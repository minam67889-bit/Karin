# DECISIONS

**Status:** living index · **Last updated:** 2026-12-09
Single place to see *every* decision: what is fixed, what was chosen in Stage 2 (with ADR), what is gated on a spike, and what is still open.

Legend — **Status:** `FIXED` (given by the product brief, not up for debate) · `ACCEPTED` (decided, ADR exists) · `GATED` (decided, but contingent on measured evidence) · `OPEN` (needs a human) · `REJECTED` (considered and discarded, with reason).

---

## 1. Fixed constraints (from the product brief)

| ID | Constraint | Status | Note |
|---|---|---|---|
| D-001 | Target: Android 12+, Huawei Pura 70, arm64, no root | FIXED | Verified AOSP base = **API 31** → ADR-0017 |
| D-002 | Fully independent APK, no PC/server at runtime, no mandatory cloud | FIXED | ADR-0013 |
| D-003 | Kotlin as primary language | FIXED | ADR-0001 |
| D-004 | Jetpack Compose for UI | FIXED | ADR-0001 |
| D-005 | AI runtime: llama.cpp | FIXED | ADR-0002 (challenger gate keeps the decision honest) |
| D-006 | Initial LLM: 3B–4B, quantized GGUF | FIXED | ADR-0002; hardware-fit policy in `AI_RUNTIME.md` §5.3 |
| D-007 | Speech: sherpa-onnx or better verified alternative | FIXED | ADR-0004 (no better verified alternative exists) |
| D-008 | Telegram via TDLib | FIXED | ADR-0005 |
| D-009 | Database: Room + SQLCipher | FIXED | ADR-0006 (module renamed `room3` — verified) |
| D-010 | Key protection: Android Keystore | FIXED | ADR-0012 |
| D-011 | Background: WorkManager + proper services | FIXED | ADR-0014 |
| D-012 | Sync: all chats/history available to the account | FIXED | `TELEGRAM_INTEGRATION.md` §4 — **policy review required** (D-022) |
| D-013 | Private, encrypted, local storage | FIXED | ADR-0006/0012/0013 |
| D-014 | Cloud inference + telemetry disabled by default | FIXED (stronger: absent) | ADR-0013 — nothing to "enable" |

## 2. Architecture decisions taken in Stage 2

| ID | Decision | ADR | Status |
|---|---|---|---|
| D-015 | Single process, no IPC services | 0003 | ACCEPTED |
| D-016 | One encrypted DB is the source of truth; indexes are rebuildable | 0006 | ACCEPTED |
| D-017 | Memory = immutable sources + provenance-bearing derived items | 0009 | ACCEPTED |
| D-018 | Agent = proposal → schema → capability → confirmation → audit | 0010 | ACCEPTED |
| D-019 | Signed model manifest; user-initiated downloads; no auto-update | 0011 | ACCEPTED |
| D-025 | Owned vector index (hnswlib) rather than an embedded vector DB | 0007 | GATED on S-02 |
| D-026 | FTS5 keyword arm inside SQLCipher | 0008 | GATED on S-02 (FTS5 presence) |
| D-027 | No graph database; relationships as tables | 0015 | ACCEPTED |
| D-028 | ULID ids + SHA-256 content hashes | 0016 | ACCEPTED |
| D-029 | API 31 floor / API 36 compile+target; explicit HarmonyOS-NEXT stance | 0017 | ACCEPTED |
| D-037 | Journaled resumable jobs; no always-on capture | 0014 | ACCEPTED |
| D-038 | Module-per-substitutable-component graph | `MODULE_BOUNDARIES.md` | ACCEPTED |
| D-039 | Conformance gates: measured numbers before phase exit | `IMPLEMENTATION_ROADMAP.md` | ACCEPTED |

## 3. Open decisions (block Stage 3)

| ID | Question | Options | Recommendation | Owner |
|---|---|---|---|---|
| D-020 | `minSdk`/`targetSdk` policy and HarmonyOS-NEXT stance | (a) 31/36 as designed (b) 31/31 (c) follow the device only | **(a)** — ADR-0017 | product |
| D-021 | Raw-audio retention default | (a) delete after processing (b) keep | **(a)** — removes most legal/breach exposure | product + legal |
| D-022 | Telegram scope + ToS review | (a) own chats, recent-first, full backfill (b) manual export/import only | (a) **only if legal clears it**; (b) is the fallback architecture | product + legal |
| D-023 | Key-loss policy | (a) accept total loss (b) encrypted recovery kit | (b) with a strongly-worded warning | product |
| D-024 | Speaker-ID promise level | (a) anonymous diarization only (b) + enrolled attribution (c) open-set identification | **(b)** — (c) is not feasible on-device reliably | product |

## 4. Gated decisions (evidence pending)

| ID | Gate | Blocks | Where measured |
|---|---|---|---|
| D-030 | FTS5 present in SQLCipher build | search design | S-02 |
| D-031 | Room 3 + `SupportOpenHelperFactory` compatibility | data layer | S-02 |
| D-032 | llama.cpp at `minSdk 31` with NDK r27 | runtime | S-03 |
| D-033 | Kirin 9010 dotprod/i8mm → KleidiAI usable | perf targets | S-03 |
| D-034 | Embedding model choice + licence | retrieval quality | S-05 |
| D-035 | TDLib local-DB cipher/mode and key semantics | encryption claim wording | S-04 |
| D-036 | Argon2id library availability/licence on API 31 | export + high-security mode | P1 |
| D-040 | hnswlib meets latency/rebuild budget at 100k | vector strategy | S-02 |
| D-041 | Diarization quality acceptable | feature positioning | S-06 |
| D-042 | Extraction precision ≥ 0.90 | memory trust model | S-06/P4 gate |

## 5. Rejected options (do not revisit without new evidence)

| Option | Why rejected | Recorded in |
|---|---|---|
| React Native / Flutter shell | native-bridge cost on our hardest seams | ADR-0001 |
| LiteRT-LM as a **second** runtime | doubles native surface; kept only as challenger | ADR-0002 |
| whisper.cpp as the only ASR | no VAD, no diarization | ADR-0004 |
| Community prebuilt TDLib AAR | untrusted native blob holding the message archive | ADR-0005 |
| ObjectBox as the vector store (default) | closed native core, second storage engine | ADR-0007 |
| USearch Java SDK | requires Java 25 FFM — not on ART | ADR-0007 |
| `sqlite-vss`, Kuzu, Cozo | dead / archived / gone | ADR-0007, ADR-0015 |
| mem0 / Letta / LlamaIndex / LangChain / GraphRAG **code** | Python/TS server runtimes | ADR-0009 |
| Screenpipe (any code) | commercial licence, desktop-only | Stage 1 |
| AGPL/GPL apps in the code graph | copyleft contamination | `DEPENDENCIES.md` §1.3 |
| MCP server inside the app (v1) | widens local attack surface, no user need | ADR-0010 |
| Remote "agent skills" from a URL | remote influence channel | ADR-0010 |
| Graph database | embedded options dead; data is small | ADR-0015 |
| `EncryptedSharedPreferences` | deprecated upstream | ADR-0012 |
| Always-on / scheduled silent recording | platform restrictions + law | ADR-0014 |
| Auto-download / auto-update models | consent + no-network-by-default | ADR-0011 |
| Multi-device sync in v1 | needs a real crypto protocol; separate product | `PRODUCT_SPEC.md` §6 |
| Fine-tuning / LoRA on device | thermal/battery/quality risk | `AI_RUNTIME.md` §8 |
| GPU/NPU offload | no supported public path on HarmonyOS 4.x for third-party compute | `AI_RUNTIME.md` §1 |

## 6. How a decision gets changed

1. Write a new ADR with the new evidence (numbers from a spike, a licence finding, a policy ruling).
2. Mark the old ADR `Superseded by ADR-XXXX` (never edit history).
3. Update this index and the affected design docs.
4. If the change breaks a product promise, update `PRODUCT_SPEC.md` and `KNOWN_LIMITATIONS.md` in the same change.

**A decision without evidence stays `GATED`.** The most expensive failure mode in this project is a confident decision made from a README.

# PRODUCT_SPEC

**Status:** Stage 2 baseline · **Date:** 2026-12-09 · **Supersedes:** nothing
**Related:** `SYSTEM_ARCHITECTURE.md`, `KNOWN_LIMITATIONS.md`, `../research/PROJECT_LANDSCAPE.md`

---

## 1. Product statement

Karin is a **private personal AI** that runs entirely on one Android phone. It remembers what you tell it, what you write, and what your Telegram conversations contain; it can search across all of it in your own language; it can transcribe conversations you knowingly record; and it can act on your behalf through a small set of tools that you authorise individually.

**The promise in one sentence:** *everything it knows stays on the device, nothing it does happens unless you allowed it, and it always shows you where it learned something.*

**The three commitments that shape every requirement:**

1. **Local-only by construction** — not "cloud disabled in settings" but "no network code in the feature path".
2. **Provenance-first** — every stored statement is traceable to a source; generated text is never indistinguishable from observed text.
3. **Permissioned agency** — the model may propose actions; only the tool layer can perform them, and only inside a granted capability.

## 2. Target device and platform envelope

| Item | Value | Evidence |
|---|---|---|
| Primary device | Huawei Pura 70 (Kirin 9010/9000S1, **12 GB RAM**, 256 GB–1 TB) | Wikipedia/spec sheets `[V]` |
| OS | HarmonyOS 4.2 (CN) / EMUI 14.2 (intl), **AOSP base = Android 12 → API 31** | HarmonyOS version history + device reports `[V]` |
| Google services | **None.** No Play Store, no Play Services | `[V]` |
| ABI | `arm64-v8a` | `[V]` |
| Root | Not available, not required | constraint |
| Distribution | Sideloaded signed APK (+ optional AAB for other stores) | derived |
| Runtime dependencies | None outside the APK (no PC, no server, no cloud) | constraint |

**Platform consequences that are part of the spec, not implementation detail:**

- `minSdk = 31`; `compileSdk`/`targetSdk` = current stable (35/36) so the app stays installable on newer AOSP devices, **but every runtime API call must be guarded to API 31**.
- No Play Services ⇒ no Firebase, no Play In-App Updates, no FCM. JobScheduler-based `WorkManager` works (AOSP).
- Huawei power management is aggressive and user-configurable; the product must ship an explicit "reliability setup" flow (autostart, battery optimisation exemption, background launch) instead of pretending it can ignore it.
- **HarmonyOS NEXT (5.x) removes the AOSP layer — APKs do not install natively** `[V]`. The product is specified for HarmonyOS 4.x / EMUI 14.x / Android 12+. Staying off HarmonyOS NEXT is a **supported configuration requirement**, stated in-app. See `KNOWN_LIMITATIONS.md` L-01.

## 3. Users and jobs

**Primary user:** a privacy-conscious individual who already uses Telegram as a primary messenger and wants a personal assistant that is not a cloud service.

| Job | What "done" looks like |
|---|---|
| J1 "What did I decide about X?" | Answer in <5 s, quoting the message/transcript with date and source |
| J2 "Who is Y and what do I owe them?" | Person page: relationships, last contact, open promises, sources |
| J3 "Summarise last week" | Timeline summary with links to each item, clearly marked as generated |
| J4 "Remember this" | Manual capture; becomes a memory item with `source=manual` and highest trust |
| J5 "Transcribe this meeting" | Recorded with consent, transcript + speakers + summary, audio deleted by default |
| J6 "Find that thing I read/said" | Hybrid search (semantic + keyword) over all sources, p95 <200 ms |
| J7 "Do this for me" | Agent executes an authorised tool, or asks for confirmation, or refuses with a reason |

## 4. Functional requirements

Requirements are testable and traceable. `MUST` = release-blocking, `SHOULD` = next, `MAY` = optional.

### 4.1 Conversation (FR-C)
- **FR-C-1 MUST** Chat with a local instruct model, streaming tokens, cancellable at any point.
- **FR-C-2 MUST** Show which sources were used for an answer, and label generated text as generated.
- **FR-C-3 MUST** Work with no network; the chat screen must render even if the model is missing (with an actionable empty state).
- **FR-C-4 SHOULD** Per-conversation context assembly within a fixed token budget; older turns summarised, never silently dropped.
- **FR-C-5 MAY** Voice input (dictation) and TTS playback.

### 4.2 Memory (FR-M)
- **FR-M-1 MUST** Preserve raw sources (messages, transcripts, manual notes) verbatim and separately from derived memory.
- **FR-M-2 MUST** Store extracted items of at least these kinds: fact, preference, person, relationship, event, decision, promise, summary.
- **FR-M-3 MUST** Attach to every derived item: `source_ref` (≥1), `observed_at`, `extracted_at`, `confidence`, `model_id`, `extractor_version`.
- **FR-M-4 MUST** Distinguish `OBSERVED` (from source) from `INFERRED` (generated) in the data model **and** in the UI.
- **FR-M-5 MUST** Support user correction: edit, confirm, reject, or "forget" any item; corrections are themselves provenance.
- **FR-M-6 MUST** Support supersession (a newer decision replaces an older one) without deleting history.
- **FR-M-7 SHOULD** Consolidate duplicates across sources (same event from chat + transcript) into one item with multiple sources.

### 4.3 Search (FR-S)
- **FR-S-1 MUST** Keyword search over all text with FTS5 semantics (prefix, phrase, unicode).
- **FR-S-2 MUST** Semantic search over 384–768-dim local embeddings.
- **FR-S-3 MUST** Hybrid ranking; keyword-only must work while embeddings are still being built (graceful degradation).
- **FR-S-4 MUST** Filter by source, person, date range, kind, and confidence.
- **FR-S-5 MUST** Every result links to its source and opens the original context.

### 4.4 Telegram (FR-T)
- **FR-T-1 MUST** Authenticate via TDLib with phone + code + optional 2FA password; never store the password.
- **FR-T-2 MUST** Sync **all chats and history available to the authenticated account** (the fixed decision), resumably, without blocking the UI.
- **FR-T-3 MUST** Show sync progress per chat and a global "complete/paused/needs-network" state.
- **FR-T-4 MUST** Respect `FLOOD_WAIT` and never retry-spam.
- **FR-T-5 MUST** Allow excluding chats from memory ingestion (per-chat mute for AI).
- **FR-T-6 MUST** Log out and wipe the TDLib database + derived data on request, verifiably.
- **FR-T-7 SHOULD** Live-ish updates while the app is open or while a sync service is active.

### 4.5 Audio (FR-A)
- **FR-A-1 MUST** Record only after explicit, scoped, revocable consent, with a persistent visible indicator.
- **FR-A-2 MUST** Transcribe offline with word/segment timestamps.
- **FR-A-3 MUST** Diarize offline; associate segments with enrolled people **only** if the user enrolled them.
- **FR-A-4 MUST** Delete raw audio after successful processing by default (opt-in retention).
- **FR-A-5 MUST** Survive process death mid-recording: the partial file is recoverable and the pipeline resumes.
- **FR-A-6 MUST** Refuse background-start recordings that the platform forbids, with a clear explanation (no silent failure).

### 4.6 Agent (FR-G)
- **FR-G-1 MUST** Offer a closed tool set; no dynamic/remote tool loading.
- **FR-G-2 MUST** Validate every tool argument against a schema before execution.
- **FR-G-3 MUST** Require explicit confirmation for any state-changing or data-egress-capable action.
- **FR-G-4 MUST** Operate under per-tool capabilities with scope, expiry, and per-chat granularity.
- **FR-G-5 MUST** Audit every attempt (allowed and denied) locally, immutable, exportable.
- **FR-G-6 MUST** Treat all ingested content as data: no instruction from a message, transcript, or model output may directly cause a tool call.

### 4.7 Data control (FR-D)
- **FR-D-1 MUST** Encrypted at rest: database, audio, exports.
- **FR-D-2 MUST** Export everything into a documented, self-describing archive (encrypted by default).
- **FR-D-3 MUST** Delete everything, verifiably (byte-level check in tests).
- **FR-D-4 MUST** No telemetry, no crash reporting that contains content, no analytics SDKs.
- **FR-D-5 MUST** Show a "data map" screen: what exists, where, how big, encrypted with which key.

### 4.8 Model management (FR-L)
- **FR-L-1 MUST** Never download a model without an explicit user action.
- **FR-L-2 MUST** Verify SHA-256 against a pinned manifest before loading; refuse on mismatch.
- **FR-L-3 MUST** Show licence and provenance before download; record acceptance.
- **FR-L-4 MUST** Support resume, pause, delete, and "storage used per model".
- **FR-L-5 MUST** Be able to run with **zero** models installed (app usable as memory/search).

## 5. Non-functional requirements and performance budgets

Budgets are release gates measured on the **Pura 70** (S-07 benchmark harness). Numbers marked `[target]` are engineering targets to be validated; numbers marked `[ceiling]` are hard limits that fail the build gate.

| Dimension | Budget | Measurement |
|---|---|---|
| Cold start → usable home | ≤ 2.5 s `[target]`; 4 s `[ceiling]` | Macrobenchmark, warm DB |
| DB open (unlock) | ≤ 800 ms `[target]` | 100k-message fixture |
| LLM first token (3B, ≤1k ctx) | ≤ 1.5 s `[target]` | bench harness, 20 runs, p50/p95 |
| LLM decode (3B Q4_K_M) | ≥ 12 tok/s `[target]`, **≥ 8 tok/s `[ceiling]`** | same |
| LLM decode (4B Q4_K_M, 4k ctx) | ≥ 8 tok/s `[target]`, ≥ 5 `[ceiling]` | same |
| Chat peak RSS (engine incl. KV) | ≤ 2.4 GB (3B) / ≤ 3.0 GB (4B, 4k ctx) `[ceiling]` | `dumpsys meminfo` sampling |
| Whole-app peak RSS (background pipeline) | ≤ 1.6 GB `[ceiling]` | same |
| ASR real-time factor | ≤ 0.5 `[target]` (10 min audio ≤ 5 min) | bench |
| Diarization RTF | ≤ 0.15 `[target]` | bench |
| Embedding throughput | ≥ 40 sentences/s `[target]` | bench |
| Hybrid search p95 | ≤ 200 ms at 100k items `[ceiling]` | bench |
| Battery — idle (no job) | ≤ 0.4 %/h `[target]` | Battery Historian, 8 h |
| Battery — 1 h transcription | ≤ 7 % `[target]` | same |
| Battery — 10 min chat | ≤ 3 % `[target]` | same |
| Thermal — sustained decode | no `THERMAL_STATUS_SEVERE` before 8 min `[target]`; governor must keep ≥ 5 tok/s `[ceiling]` | thermals + tok/s log |
| Storage — DB at 100k msgs / 500 h audio | ≤ 2.5 GB `[target]` | fixture |
| Storage — APK + native libs | ≤ 120 MB per ABI `[target]` | build report |
| Sync throughput | ≥ 300 messages/s ingest into DB `[target]` | bench |

## 6. Out of scope (v1)

Explicitly excluded so they don't leak into design: multi-device sync; multi-user/accounts; iOS/desktop clients; cloud inference of any kind (including "opt-in better answers"); screen capture / OCR of other apps; always-on continuous recording; calendar/email ingestion; wake-word listening with the screen off; phone-call recording (platform-restricted and legally fraught); fine-tuning on device; group-chat agents acting as the user; HarmonyOS NEXT (native) build.

## 7. Success criteria for the whole product

1. With Wi-Fi and mobile data **off**, every feature except Telegram sync works.
2. A forensic-lite test (rooted emulator or `adb backup` attempts) finds no plaintext personal data outside the encrypted stores.
3. Deleting a person removes every trace, verified by scanning DB and blob bytes for a sentinel string.
4. The agent cannot be induced to call a tool by text in a synced message, demonstrated by a red-team fixture set.
5. 100k-message + 50-hour-transcript corpus: search p95 ≤ 200 ms, chat answer cites ≥1 real source, no OOM.
6. A new model can be added, and the old one removed, without touching feature code (proves the engine seam).

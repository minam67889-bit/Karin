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

---

## Stage 3 implementation decisions (D-043 … D-049)

### D-043 — Kotlin 2.x with `explicitApi()` in library modules
Every public declaration in a library module states its type and visibility or the build warns.
Cost: more verbose sources. Benefit: the public surface of each module *is* its documented
boundary, which is the property `docs/MODULE_BOUNDARIES.md` relies on. App module is exempt.

### D-044 — Manual dependency graph instead of Hilt
`AppGraph` constructs every substitutable component in one file. Rejected Hilt: annotation
processing adds build time and a second source of truth for wiring, and this app has ~15
components with a strict single-process lifetime (ADR-0003). Revisit if the graph exceeds ~40
bindings or needs scoped subgraphs.

### D-045 — `native/` is fetched, never committed
`scripts/fetch-native.sh` clones llama.cpp and hnswlib at pinned commits and writes
`native/*.commit`; `scripts/check-invariants.sh` verifies the checkout matches the pin. A
committed 300 MB C++ tree would make every clone slow and every diff unreadable, and would hide
which commit is actually linked.

### D-046 — Exact vector index first, ANN second
`BruteForceVectorIndex` is the first `VectorIndex` implementation: it makes retrieval testable
before hnswlib exists, and it is the correctness oracle the ANN index must match on fixtures.
It is not the shipping index (linear scan does not meet the p95 ≤ 200 ms gate at scale) — that is
why ADR-0007 (hnswlib + own JNI) stands unchanged.

### D-047 — `JobJournal` in memory first, Room next
Recovery semantics (idempotent enqueue, lease, retry, `reconcileInterrupted`) are pure logic and
were implemented and specified before the storage exists. The Room-backed store must satisfy the
same interface; the in-memory one stays for tests.

### D-048 — No `INTERNET` permission until the network module exists
The M1 manifest declares no network permission at all, so the "no cloud" claim is verifiable by
`aapt dump permissions` rather than by reading code. The permission is added together with
`:sync-telegram` and its `NetworkPolicy`, and `scripts/check-invariants.sh` fails the build if it
appears earlier.

### D-049 — Hash embedder is never used for quality claims
`HashEmbedder` exists to wire and test the pipeline. Any retrieval quality metric produced with it
is meaningless, so the quality gate (precision ≥ 0.90, citation validity ≥ 0.95, recall@10 ≥ 0.80)
is explicitly **not** evaluated against it — those numbers require the ONNX embedder (S-05).

### D-050 — Coordinates verified against published metadata; `compileSdk 35`, AGP 8.7.3, Kotlin 2.1.20
Stage 2 marked several versions "to be pinned at build time". They are now pinned **after checking
the repositories** (`androidx.room`…, `androidx.room3`…, `compose-bom`, AGP, KSP metadata):
Room 2.8.5 *and* room3 3.0.3 both exist (the Stage-2 note that old `room` was gone was wrong —
`androidx.room:room-runtime` is still published), Compose BOM 2024.12.01 exists, the earlier
catalogue's `2026.11.00` did not. Chosen: AGP 8.7.3 + Gradle 8.11.1 + Kotlin 2.1.20 + BOM
2024.12.01 + `compileSdk/targetSdk 35`, because that combination is the most conservative one that
builds a Compose app today. `compileSdk 36` is a later, separately verified bump.

### D-051 — M1 ships without Room, SQLCipher, Tink, WorkManager
Unresolvable or unproven coordinates in the build path make the app unbuildable, which violates the
"keep it buildable at every step" rule. So: entities are plain DTOs, `KarinDatabase.open()` is an
explicit `UnsupportedOperationException`, blob encryption uses JCE AES-256-GCM instead of Tink, and
`ReliabilitySetup` uses framework APIs instead of WorkManager. **This is a deferral, not a
redesign**: ADR-0006/0012 still stand, and S-02 must decide Room 2.8 vs room3 3.x with SQLCipher on
API 31 before M3.

### D-052 — `INTERNET` is declared now, gated by `NetworkPolicy`
The user authorised granting access where it is needed (TDLib). The permission is in the manifest so
the packaging is honest about what the finished app needs, while `NetworkPolicy.isAllowed()` returns
false for every purpose and no network stack is linked. `scripts/check-invariants.sh` fails if the
permission exists without that guard file. Recorded as SF-12.

### D-053 — Encrypted JSON documents instead of SQLCipher, until S-02 proves the database
Chats, cards and the model registry are AES-256-GCM JSON files under the Keystore-wrapped key
(`EncryptedJson`, atomic tmp+rename). Reasons: SQLCipher+Room has never compiled here (KI-02);
plaintext storage is not an option; and the app must be *usable* now. Limits are explicit — whole
file rewritten per change, conversation count capped at 200 — and M3 replaces it with the encrypted
database, keeping the same repository interfaces.

### D-054 — The chat template is a per-model, user-visible setting
ChatML is the default (Qwen/Yi and most 2024+ instruct GGUFs), with Llama-3 and plain fallbacks.
Rejected: Jinja templates from GGUF metadata via llama.cpp's `common` library (SmolChat does this),
because it drags another static library into the ABI and hides a failure mode where a wrong template
produces confident nonsense. A wrong choice is recoverable by the user in two taps.

### D-055 — Model import copies the file; loading from the picker's fd is deferred
Copy + SHA-256 while streaming, progress shown, `.part` file discarded on failure. ChatterUI's
"use external model" mode (no copy) needs a `ParcelFileDescriptor` held for the model's lifetime;
deferred so the first version cannot leak a descriptor or lose access mid-generation.

### D-056 — Knowingly using `llama_batch_init` / `llama_decode` at the pinned commit
They are marked deprecated at `5e01c72…` in favour of `llama_batch_ext_*` + `llama_process`.
Migrating now would be untested code against an API with no examples at that pin; the deprecated
functions are present and unchanged. Revisit when the pin moves.

### D-057 — Typed cards + pinned "core" facts (the memory-tree trunk)
Adopted from iva-agent (MIT, ideas only): raw first, derived second; a small core that is always in
the prompt; typed cards (note/fact/person/decision/idea) instead of one undifferentiated notes pile.
The core budget is enforced where the prompt is built (~1200 chars chosen in the UI), not by hope.

### D-058 — No bundled model weights, ever
The APK ships zero GGUF. The user imports their own file, sees its SHA-256, and the licence is
between them and the model author. This keeps the APK under 30 MB, avoids the unverified-licence
problem (L-06) and keeps the download honest.

### D-059 — The UI states engine failure instead of hiding it
If the native library is missing, the Status tab says "not loaded" and the chat reports
`LLM_NATIVE_MISSING` — the same honest-failure rule as `UnavailableAsrEngine`. A silent "empty
answer" would be indistinguishable from a broken model.
### D-060 — Build logs are published to a `ci-logs` branch, not to a chat log

**Context.** From this environment the Actions log blobs are unreachable, and the issue-comment
diagnostics channel silently stopped posting. Three consecutive iterations were spent guessing why a
"successful-looking" step had actually failed.

**Decision.** On every run, a best-effort step writes `test.log`, `native.log`, `apk.log` (tail-capped)
and `status.txt` (step outcomes, native artefacts, APK native-lib table) to a force-pushed `ci-logs`
branch, readable through the contents API. The branch is a scratch channel, never merged, never a
source of truth for code.

**Consequence.** Any future failure is diagnosable in one call. Cost: one extra small branch.

### D-061 — "The native engine was built" means `libllama.so` exists

**Context.** The first assertion grepped for a CMake `STATUS` message; Gradle swallows CMake configure
output, so a *successful* llama.cpp build was reported as a stub and the APK was assembled from the
stub instead.

**Decision.** The native step succeeds only if the build produced `libllama.so` (the real path links
llama/ggml as shared libraries; the stub links neither). The build is offline-first with an online
fallback, because AGP resolves `lint-gradle` at configuration time and that artefact is not always
cached.

**Consequence.** A stub can no longer pass as the real engine, and a rate-limited cache no longer
costs the whole native build.
### D-062 — Language is per segment; mixed text is a first-class case

**Context.** The owner speaks Persian, English and both in one sentence, and the same applies to messenger
text. A document-level language tag would make a Persian message unreachable from an English query.

**Decision.** `TranscriptSegment.language` and message rows carry `fa`, `en`, or `null` for mixed. The
`null` case is written deliberately when neither script holds ≥80 % of the letters
(`core-common/…/Bilingual.kt`). Retrieval folds both languages with one function
(`FarsiNormalizer` + `Bilingual.searchTokens`); stored text is never rewritten. The assistant mirrors the
user's language, including a deliberate mix.

**Rejected.** (a) A single document language field — see above. (b) Translating everything to English at
ingest — destroys the original wording, which is the evidence. (c) A language-detect library — a 40 MB
dependency for a decision 30 lines of script counting make, and it guesses wrong on short utterances.

### D-063 — Speech recognition must be multilingual, not "Persian model + English model"

**Context.** Two monolingual models cannot handle a sentence that switches mid-clause, and the owner will not
know in advance which language a conversation will be in.

**Decision.** One multilingual ASR family (Whisper-class via sherpa-onnx, ADR-0004) with `language=auto` per
segment, plus the `Bilingual.languageHint` as a prior. Persian-only and English-only models are rejected for
the default profile. If a phoneme-level code-switch issue shows up in practice, the fallback is to run the
segment twice (once per language) and keep the higher-confidence result — measured, not assumed.

**Status.** Specified only; no ASR is built (`docs/AUDIO_PIPELINE.md`).

### D-064 — Mycelia's spine, without always-on recording

**Context.** Mycelia is the closest prior art to the stated goal ("something like Mycelia, on a phone"), but it
is a desktop recorder whose premise is continuous capture.

**Decision.** Adopt its three structural ideas — explicit **boundary reasons** per segment, a
**multi-resolution timeline** (raw item → session → day → entity), and a **per-stage retry state machine** —
and reject continuous raw recording, which `AUDIO_PIPELINE.md` §2 already forbids on consent and battery
grounds. `docs/LIFELOG_MODEL.md` is the resulting design.

**Consequence.** Capture is always VAD-gated and visibly indicated; the cheapest way to "remember everything"
is a transcript with PCM deleted within a minute, not a disk full of audio.

### D-065 — Non-Telegram messengers are imported by share sheet, not scraped

**Context.** Messenger chats are part of the life-log, but only Telegram has a first-class integration
(TDLib, own API keys). WhatsApp/Instagram/SMS have no supported local API.

**Decision.** Third-party messenger content enters through an explicit share-sheet import or a per-app,
opt-in notification listener — never an accessibility scrape of another app's UI. Each import records which
app it came from as provenance.

**Consequence.** Threading and edits are imperfect for imported chats (noted in `LIFELOG_MODEL.md` §5), and
that is stated in the UI rather than hidden.
### D-066 — Always-on listening is a foreground service with a VAD, not a 24/7 taper

**Context.** The owner wants continuous capture at home and confirmed that processing may be manual or
batched every few hours. A raw 24 h PCM stream is ~2.7 GB/day and makes transcription the bottleneck
rather than the point.

**Decision.** One `AudioRecord` at 16 kHz mono inside a `microphone` foreground service, gated by an
energy VAD with an adaptive noise floor; only **speech** is written, as encrypted per-utterance segments
with the boundary reason recorded. Idle hours cost CPU and zero disk. PCM is deleted as soon as a
transcript exists; untranscribed audio is purged after 24 h (`CaptureService.RETENTION_MS`).

**Consequences.**
- Silence and room noise never reach the disk, so a day of "nothing happened" is a few KB of index.
- The notification cannot be dismissed or hidden. A recording the owner cannot see is malware, not a
  feature; the UI also links the battery-optimisation exemption because Huawei kills long sessions.
- No boot receiver: a microphone service may only start while the app is visible (API 31+), and silently
  restarting capture after a reboot is exactly the behaviour the threat model forbids.
- Energy VAD first because it is testable on the JVM and costs ~nothing; Silero replaces it behind the
  same API when the ONNX runtime ships (`AUDIO_PIPELINE.md` §1). A door slam is <250 ms and is discarded.

### D-067 — Segments are files, transcripts are records; audio never becomes the memory

**Context.** Deciding what "the memory" is determines retention, encryption granularity and deletion
semantics.

**Decision.** The PCM segment is *evidence* with a short life; the transcript is the *record* and is what
provenance points at. `SegmentSpool` binds each audio file to its record id as AES-GCM associated data,
so a moved or renamed file fails to open instead of leaking. Deleting a segment deletes audio and record
together — a row without its bytes would be a lie in the list.

**Consequence.** Until ASR exists, the capture tab shows real durations and sizes but no text; that gap
is visible in the UI rather than filled with a fake transcript.
### D-068 — TDLib is built by CI and shipped as a prebuilt; the app admits when it is absent

**Context.** Real Telegram sync means TDLib, and TDLib has no Android binary distribution: it needs a
cross-compiled OpenSSL plus a 20–30 minute build. Putting that inside the release job would make every
push cost three quarters of an hour and would let a native failure block the APK.

**Decision.** A separate workflow (`tdlib.yml`) builds `libtdjson.so` for `arm64-v8a` (NDK 27, API 31,
OpenSSL 3.0, no LTO) and publishes it as the release asset `tdlib-arm64`. `build.yml` restores that
asset when it exists; the app's CMake links the real library then, and otherwise builds a stub that
reports `available = false`. The Telegram tab reads that flag and refuses to pretend.

**Rejected.** (a) Export-import instead of sync — the owner explicitly rejected it. (b) Vendoring a
third-party prebuilt binary of unknown provenance into the repository. (c) A TDLib fork with the JSON
client replaced by a Kotlin one — TDLib has no such seam.

**Consequence.** The release is always buildable in ~10 minutes; the Telegram feature appears the
moment the prebuilt asset exists, and its absence is visible in the UI rather than being a silent no-op.

### D-069 — API credentials are user data, never build data

**Context.** Telegram apps need `api_id`/`api_hash` from my.telegram.org. Baking one pair into the APK
would make every install share one application identity and put the pair in every clone of the repo.

**Decision.** Both are typed into the Telegram tab and stored in the encrypted document store under the
Keystore-wrapped data key (`TelegramStore.credentials`). No default, no `BuildConfig` field, no CI
secret. The password and login code are handed to TDLib and never persisted.

**Consequence.** The first launch of the Telegram tab asks for the pair once per device. Anyone who has
pasted a pair into a chat should reset it in my.telegram.org; the repository contains no credentials.
### D-070 — Two pipelines: a 4-minute check on every push, an APK only when asked

**Context.** Every push ran the whole thing — NDK install, a llama.cpp build, 250+ Gradle tasks, unit
tests and APK assembly — so a one-line compile error cost 10–15 minutes to discover. With TDLib added
and Maven Central answering 429 to cold caches, that loop became unbearable and it was the loop, not
the app, that was slow.

**Decision.** Split by intent:
* `check.yml` — on every push: structural invariants, documentation integrity, `gradle test` for all
  modules and `:app:compileDebugKotlin`, with **`-Pkarin.native=false`**. No NDK, no CMake, no APK.
  Compiled Kotlin is the thing a commit is judged on; native builds are verified in the APK job.
* `build.yml` — only on `[apk]` in the commit message or a manual dispatch: native engine + APK +
  release. Its unit-test step no longer duplicates what `check.yml` already proved in the same commit.
* `app`'s CMake and `ndkVersion` are gated on `-Pkarin.native`, exactly like `engine-llm` already was,
  so a Kotlin-only check cannot fail on a missing NDK.

**Consequence.** Measured on this repo: the old single pipeline took **20 minutes** per push (run
`48520232331`); the new check job takes **88 seconds** warm (run `48530063447`) and 4 minutes cold.
The inner loop can no longer be blocked by native toolchains, Maven rate limits or release publishing.
The trade-off is explicit: an APK exists only for a commit that asked for one.

## D-071 — Release signing key: generated once, kept out of the repository, injected by environment

**Problem.** An Android update is only accepted if it is signed with the same key as the installed
app. For a personal app that will be updated for years, losing the key means every device must be
uninstalled and reinstalled, losing the encrypted database with it.

**Decision.** A single PKCS#12 key (`karin-release.p12`, RSA 4096, `CN=Karin Personal`, 30-year
validity, alias `karin`) is generated once. It never enters git — this repository is public, and a
published release key is worse than none. `app/build.gradle.kts` resolves signing material in this
order:

1. environment: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD`,
   `ANDROID_KEY_ALIAS` — written from GitHub Secrets into `build/signing/release.p12` at build time;
2. `signing/keystore.properties` — the local developer file, git-ignored.

If neither is present the release variant is left unsigned instead of failing: a debug build must
still be possible on a machine without the key. v2+v3 signatures, no v1 (minSdk 31).

**Consequences.** CI can sign only if the four secrets exist; the *owner* must create them, because
the automation token in this session is denied on the Actions secrets endpoint (`gh secret set` →
403). `signing/HOW_TO_UPLOAD.md` holds the exact commands. Two backups of the `.p12` outside the
repository are required — there is no recovery path without them.

## D-072 — Transcription is a queue of jobs, not a loop inside the recorder

**Problem.** Whisper needs minutes per hour of speech. If transcription runs in the capture service,
the recording either stops or the phone is unusable while it runs; and a segment recorded before a
model was imported would be skipped forever.

**Decision.** Capture only writes segments. `TranscriptionQueue` feeds each pending segment through
the existing `JobRunner` (lease, retry, terminal `FAILED`) with a `Stage.TRANSCRIBE` handler, and
`SegmentSpool.markTranscribed` deletes the PCM in the same write that records the text.

**Honesty rules that fall out of it.** No whisper native library, no imported model, or an
English-only `.en` model → the queue returns the *reason* and marks nothing done; the Record tab shows
the pending count so the gap is visible rather than looking like an empty day. A clip that yields no
speech is a terminal failure, not an empty transcript.

## D-073 — The model's knowledge of the owner is retrieval, and every block carries its source

**Problem.** The chat model is a stock GGUF. Everything true about this person lives in cards,
speech transcripts and synced Telegram messages. Feeding all of it into a 4k context is impossible,
and feeding none of it makes Karin a generic chatbot with the user's name on it.

**Decision.** `SessionRetriever` ranks cards, transcripts and Telegram messages by term overlap over
`Bilingual.searchTokens` (the same fold used for Persian/English matching), then `ChatEngine` renders
the winners through the existing `ContextAssembler`, so each block is a `<data id=… src=… trust=…>`
fence. Pinned cards always come first; they are the owner's own instructions.

**Consequences.** An answer that cites nothing is visibly unsourced. Ranking is explainable (term
overlap + recency), which matters when a wrong answer must be traced. Embeddings replace the scorer
later, behind the same `ContextRetriever` interface; `ContextAssembler` needs no change for that.

## D-075 — The JNI bridges are compiled against the real upstream headers in the fast check job

**Problem.** `check.yml` compiles Kotlin. The two JNI bridges (`whisper_jni.cpp`,
`td_json_jni.cpp`) are C++ that only ever runs behind `-Pkarin.native`, i.e. in an opt-in APK build.
A wrong struct field or a renamed C API would therefore compile green for days and then fail in a
release — exactly the failure mode that makes a "working" claim worthless.

**Decision.** `scripts/check-jni.sh` fetches the headers of the *pinned* commits (`whisper.cpp`
`96ec4d98…`, TDLib `v1.8.71`), plus a minimal `jni.h` stub, and compiles both bridges twice: once
with `KARIN_*_REAL=1` (the real path) and once with `=0` (the stub path). It runs as its own job on
every push, with the headers cached.

**Consequences.** A C API change or a typo in a JNI signature now fails the 90-second job. The check is
*syntax and types only* — it proves the C++ and the header agree, not that the archive links or that
the model loads; those remain APK-job evidence. Verified locally: all four configurations clean under
`-Wall -Wextra`.

## D-077 — Semantic search uses llama.cpp, not a second native runtime

**Problem.** Term overlap cannot answer «چی در مورد قرارداد گفتم» when the sentence said «امضا نکردم».
Persian makes this worse: the same idea arrives with different affixes and spelling.

**Decision.** Embeddings come from the llama.cpp that the APK already ships, through
`engine-llm/src/main/cpp/embed_bridge.cpp` + `NativeEmbedder` (GGUF embedding models: bge, e5, gte,
snowflake-arctic). Vectors are L2-normalised in C++, stored encrypted next to the transcripts, and
compared by linear scan (`SemanticIndex`). The owner marks an imported GGUF as the embedding model
explicitly (`ModelManager.promoteToEmbed`), because a chat model quietly used for embeddings produces
vectors that rank nonsense with no visible symptom.

**Consequences.** One native stack to build, cache and debug instead of two (no ONNX Runtime, no
second ABI matrix). Cosine is weighted *below* an exact term match (`SEMANTIC_WEIGHT = 0.7`): a shared
word is evidence, a similar vector is a hint. Without an embedding model, search degrades to terms and
says so — it never silently returns worse results while claiming to be semantic.

## D-078 — Transcription also runs from WorkManager, not only while recording

**Problem.** Recording is a foreground service, but the phone spends hours locked, the app is killed
by EMUI, or a session ends at night. Speech then sits as audio with no text, and the capture service's
own loop is not running to fix it.

**Decision.** `TranscriptionWorker` (periodic, 6 h, `setRequiresBatteryNotLow`) unlocks the same
encrypted store the UI does and runs the same `TranscriptionQueue`; a one-off run is enqueued when a
capture session stops. The work is unique (`KEEP`), so re-enqueueing after every boot is a no-op.

**Consequences.** Text appears without opening the app. A device that has never been unlocked cannot
produce text (the key lives in the Keystore), and the worker returns `retry`, not a fake success. The
worker is also the place where the semantic index is brought up to date, because that is the other
thing that falls behind when nobody opens the app.

## D-079 — The release key was regenerated, and an unsigned release APK is now labelled as such

**Why regenerated.** `signing/karin-release.p12` (D-071) disappeared when the development environment
was rebuilt: the folder is git-ignored by design, so it has no other copy. No signed APK had ever been
produced with it — the only release asset published so far is `-release-UNSIGNED.apk` — so no installed
application depends on that certificate and replacing it costs nothing today. It would cost everything
tomorrow.

**What exists now.** A fresh PKCS#12 (RSA 4096, `CN=Karin Personal, O=Karin, C=IR`, valid until
2056-12-02, alias `karin`, 44-character random password), a local `keystore.properties`, and
`signing/SIGNING_KEY.txt`: one base64 line holding the keystore **and** its passwords, which is exactly
the shape `SIGNING_KEY` accepts.

**Why one secret and not four.** A secret that is set once and forgotten is safer than four that can
drift apart: a missing password secret produces an APK that fails to sign *silently*, and the failure is
only noticed at install time. Individual secrets are still honoured when present, so rotating one is
possible.

**Unsigned is now a visible outcome, not a silent one (KI-32).** The build asserts nothing about a
missing key (a person without the secret must still be able to build), but it *does* refuse to call an
unsigned APK a release: the asset is renamed `-release-UNSIGNED.apk`, the run summary says
"❌ The release APK is UNSIGNED" with the reason, and the step raises an error annotation.

**The rule that remains.** The key leaves this repository only as a secret, and the owner keeps three
copies off-machine (password manager, USB, paper). Losing it is not a build problem; it is the end of
updates for every installed copy.

## D-080 — The model reads only the chats the owner picked, and history is fetched on demand

**Problem.** The first Telegram implementation synced every chat it could see and let all of it into
retrieval. That is backwards for a personal assistant: a group of memes or a news channel is not
evidence about the owner, and a 4k-token prompt filled with it is worse than an empty one. It also
invited flood-waits, because the only interaction available was "sync everything".

**Decision.** Telegram is browsed, then chosen:

1. **Chat list first** — `refreshChatList()` asks TDLib for conversations and stores *titles only*
   (one `getChat` per unknown id, cached forever after). No messages.
2. **Selection is explicit** — each chat has a checkbox; `telegram_selection.json` records the chosen
   ids. `SessionRetriever` ignores messages from any other chat, so nothing unselected can reach a
   prompt or the search box.
3. **Fetching is per chat and on demand** — the chat view has "Fetch newest" and "Load older", which
   call `getChatHistory` for that one conversation. Nothing is pulled in the background.
4. **Stored ≠ remembered** — messages stay in the encrypted store so they are searchable *if* chosen,
   and `FLOOD_WAIT_N` is respected per chat rather than by a global loop.

**Consequences.** An empty Chat tab is now a *choice*, not a bug: the Memory tab says how many chats
are in memory, and the Telegram tab says "select at least one chat" instead of quietly syncing
everything. Automatic background sync can come back later as an explicit per-chat option.

## D-081 — Models are one screen, three kinds, and a URL is a valid way to obtain them

**Problem.** The app shipped with a file picker and a sentence in a docs file. Which of the three
model kinds a `.gguf` was, where it should come from, and why a file "imported successfully" still did
nothing, were all invisible. That is not a feature gap, it is a usability defect: the owner could not
start.

**Decision.** A **Models** tab with one card per kind:

| Kind | File | Role |
|---|---|---|
| chat | `.gguf` (multilingual) | answers questions |
| speech | whisper `ggml-*.bin` (never `.en`) | turns recordings into text |
| embedding | `.gguf` (bge / e5 / nomic …) | makes search cross fa/en |

Each card states what the file is for, names concrete files and where they live, offers **Import**
(SAF picker, real display name) and **Download** (paste an `https://` link), and shows the active
file with use/delete. The kind is guessed from the file name — an embedding family name or not — and
the guess is overridable, because a wrong kind fails deep inside native code with no useful message.

Downloads write `.part` and rename only when the byte count matches `Content-Length`; a partial file
can therefore never be registered as a model. Only `https://` is accepted.

## D-083 — One transcriber, cool-down between passes, and the phone's temperature counts

**Problem.** After the first on-device session the phone was hot. Three things ran whisper without
knowing about each other: the capture service loop, the periodic `TranscriptionWorker`, and the button.
On a single phone that means several threads decoding the same audio at once — heat, battery, and no
extra text.

**Decision.**
* `TranscriptionQueue` holds a `Mutex`; a second caller gets `already transcribing` instead of starting.
* The service loop is 30 s with a **20 s cool-down after every pass**, and two windows per pass (the
  worker does three per run). Whisper is a background chore here, not a race.
* Default decode threads dropped from 4 to **2**. Slower per window, markedly cooler.
* Counters reset per pass, and "Clear counters" exists, because a number from a previous run that
  reappears after a stop is indistinguishable from a stuck app.

**Consequence.** Text appears seconds-to-a-minute after speech instead of immediately. That is the
right trade for a device that is worn all day; the "Transcribe now" button still runs a bigger pass.

## D-084 — The Telegram session survives closing the app, and the screen says what the client is doing

**Problem.** Reopening the app looked like being logged out: the client was only started when a button
was pressed, and the TDLib database lock was never released on exit. Nothing on the screen said whether
TDLib was connecting, waiting for a code, or idle — so "broken" and "quiet" looked identical.

**Decision.**
* `TelegramController` reconnects by itself in `init` when credentials are stored; TDLib's own database
  in `filesDir/td/db` holds the session, so only the *parameters* need to be resent.
* `TelegramEngine.close()` — close the client, keep the login — runs from `onDispose`, releasing lock.
* `restart(apiId, apiHash)` closes and reconnects: the escape hatch for a client left half-open by a
  killed process, which previously had no way out short of reinstalling.
* The tab opens with a **What is happening** card: TDLib linked or stub, session step, connection state,
  chats known, chats in memory, messages stored, and the last error. The Record tab has the same idea
  for speech.

## D-085 — Speech-to-text became a button plus an hourly queue, and the model load is visible

**Problem (the owner, after a real session).** Nothing appeared in memory. Waiting five minutes produced
no transcript. The phone stayed warm the whole time. Model loading was a black box with no evidence that
it happened at all. The app was running whisper every 30 seconds next to a live microphone — the hottest
possible arrangement, for output nobody could see.

**Decision.**
* The capture service **does not transcribe at all** any more. Removing the loop is the heat fix: the
  microphone stopped competing with two decoder threads.
* **"Transcribe now" is the fast path.** One press reads two windows (`MANUAL_WINDOWS`), reports what it
  did, and stops. A person waiting gets text in a minute; nobody waits while the phone is in a pocket.
* **The automatic path is the hourly `TranscriptionWorker`** — one window per run, `BatteryNotLow`,
  scheduled `UPDATE` so an installed update replaces the old schedule. That is the "put the rest in
  hourly slots" the owner asked for.
* **A failed load is an event, not a retry loop.** Each failure is counted; back-off is 5 min, then 15,
  then an hour; after `MAX_LOAD_FAILURES` (3) the queue refuses to try by itself until the owner presses
  a button. A loop that re-loads an 800 MB model every 30 s is how a phone burns without producing text.
* **Loading is visible.** `TranscriptionQueue.Progress` carries `phase` (idle/loading/transcribing/
  failed), the model file, the load duration in ms, the free heap, the failure count and the engine's own
  error sentence. The Record tab prints them; a **Test model load** button loads on demand, and the Models
  tab has a **Load speech model now** button plus the same diagnostics.
* Load failures are explained in words a person can act on: no native library, file missing, truncated
  download (under 1 MB), or `whisper could not open it` with the free heap and the model size — because
  "not enough RAM for 800 MB" and "corrupt file" are the two things that actually happen.
* `android:largeHeap="true"`: whisper allocates through malloc, and the process limit is what decides
  whether a large model opens at all.

**Consequence.** Text is no longer produced seconds after speech unless the owner presses the button or
the hour turns. That is the trade he asked for — cooler phone, visible causes, bounded work.

## D-086 — One TDLib client per process, a graceful close, and store errors that are not silent

**Problem.** Reopening the app looked like a wipe: the session did not resume, and the chats and the
selection disappeared, even though their files were still on disk.

**Decision.**
* **The client is process-scoped** (`TelegramHost`). It used to be created inside the Compose tree, so
  every activity recreation opened a second client on the same `td/db` directory — and the second one is
  the one that fails. `connect` is idempotent, so re-entering the tab costs nothing.
* **The screen never shuts TDLib down.** `DisposableEffect`-on-exit called a hard `TdClient.close()`,
  which destroyed the handle while TDLib was still writing its auth key. `close()` is replaced by
  `suspend fun shutdown()`: send `close`, wait for TDLib's own `authorizationStateClosed` (5 s cap), then
  destroy. Only "Restart TDLib" and "Forget account data" use it.
* **Stored chats are shown regardless of the auth step.** Hiding them behind `AuthStep.READY` made a
  resumed-but-still-connecting session look exactly like a deleted history.
* **A read failure is recorded, not swallowed.** `EncryptedJson` used to catch every decryption error and
  return the empty state; `StoreHealth` now keeps the file name and the exception, the Telegram card and
  the Status tab print them, and "0 chats" can no longer mean both "you have none" and "this file did not
  open". Nothing is deleted in the process.

## D-087 — A control that cannot be found does not exist

**Problem (the owner, on the first APK with D-085).** "No text came. Where is *Test model load*? I don't see
it." He had found *Load speech model now* in Models, pressed it, and got a 500 ms load — which is the
expected cost of opening a model file and proves nothing about transcription. The Record tab was a plain
`Column`: once the cards above the fold were taller than the screen, everything below — including
"Transcribe now" and "Test model load" — was clipped with no way to scroll to it.

**Decision.**
* The Record tab is a `LazyColumn`; everything scrolls.
* **Speech → text is the first card**, directly under Start/Stop, with the big button, the number of waiting
  segments, elapsed seconds while a pass runs, and the error if one happened. Diagnostics moved below it.
* The button's label is the state: "Transcribe now · 3 segment(s) waiting" / "Working… 12s (2 windows)" /
  "Nothing waiting — record something first".
* Two words are kept apart everywhere: **opening** a model (fast, proves whisper can read the file) and
  **converting** (slow, produces text). The Models tab says this next to the buttons and gained
  "Transcribe one window now", so the question "does this model work?" can be answered where the model is
  chosen.
* A pass runs on `AppSession.workScope` (main dispatcher, supervisor): leaving the tab no longer cancels a
  minute-long decode and leaves the audio pending again.

## D-088 — A plain-text log on the phone, because "it broke" has to become a sentence

**Problem.** Every round of this project ended the same way: the owner reports a symptom, and the answer
requires numbers that only exist inside a running phone. Logcat needs a cable and dies with the process;
Android drops `Log.d` in release builds; the screenshot shows a label, not a cause.

**Decision — `DiagnosticLog`, one file, `files/karin/logs/karin-log.txt`.**
* One line per event: `time  LEVEL  AREA  message  key=value …`, `ERROR` for failures with the exception,
  its message and the first stack frame.
* Bounded: 2 MB, then rotated to `karin-log.1.txt`. A diagnostic that fills the disk is a bug of its own.
* Never fatal: every write is inside `runCatching`; if the log cannot be written, the app carries on.
* **No secrets and no content.** Never a phone number, login code, password, `api_hash`, transcript text or
  Telegram message. Sizes, counts, file names, state names, exception messages only.
* Areas: `APP` (start, heap, device), `SESSION` (unlock), `MODEL` (import/registration),
  `SPEECH` (probe, pass start/end, load ok/fail with reason, per-window result and failures),
  `CAPTURE` (start/stop, every saved segment with duration and bytes, recorder errors),
  `TELEGRAM` (every line the engine already shows on screen, now persisted), `STORE` (every document that
  failed to read or write), `CHAT` (model load and generation failures), `SNAPSHOT` (the numbers on the
  Record and Telegram tabs, on demand).
* **Readable and exportable from the app**: the Status tab shows the path, the size and the last 30 lines,
  with **Copy** (clipboard), **Save to Downloads** (`MediaStore`, no permission needed on API 31+) and
  **Clear**. Record and Telegram each have a "write these numbers to the log" button so the state at the
  moment of a problem is captured, not just what happens afterwards.

**Consequence.** A screenshot of the log, or one pasted copy, now contains enough to distinguish "no audio
was recorded", "the model did not open", "the model opened and produced no words" and "the pass was
cancelled" — the four cases that were indistinguishable for three rounds.

## D-089 — Whisper stopped pretending everything was fine: bounded windows, parked audio, honest speed

**Problem (the owner).** "It is slow, in most cases the audio is dropped and never converted, English and
Persian alike, and it makes the phone hot." All four were true and three of them were our fault, not
whisper's:

1. a window up to 25 s on two threads could take minutes, which looks exactly like a hang;
2. audio whose PCM could not be read was dropped **silently** by the coalescer — the window vanished, the
   segments stayed "pending" for ever, and every pass re-did the same work;
3. a window whisper refused was retried on every pass with no limit, so the same unreadable 10 s cost
   minutes, again and again, with nothing to show;
4. two threads decoded *slower* while the phone stayed warm for longer — the "gentle" setting was the
   hotter one in wall-clock terms.

**Decision.**
* **Windows are 12 s, not 25**, on **four** threads. A single decode is bounded, a failure costs a bounded
  amount, and the pass ends sooner than the phone cools down.
* **Nothing is dropped silently.** `SegmentCoalescer.coalesce()` returns the windows *and* the ids whose
  audio could not be read; those are parked immediately and counted.
* **A strike is counted per window** that ended without text, and after `SegmentSpool.MAX_ATTEMPTS` (3) the
  segment is **parked**: excluded from `pendingTranscription()`, still on disk, visible as a number, with a
  **"Try the parked ones again"** button that resets the counters.
* **Speed is a choice the owner can see**: "Fast · 12 s · 4 threads" or "Careful · 25 s · 2 threads", with
  the trade-off printed next to the buttons.
* Every decision above is logged (`SPEECH` area) so the next report comes with numbers.

**What this does not fix.** Whisper on a phone is still a background chore, not dictation: it costs
seconds per minute of speech and it will always be the hottest thing the app does. If that is not
acceptable, the honest options are a streaming offline engine (Vosk/sherpa-onnx, small models, low heat) or
a cloud recogniser (fast and accurate, but the audio leaves the phone). That is a product decision, not a
tuning one.

## D-090 — A pass has a beginning, an end, and a receipt

**Problem (the owner).** "Stop and resume should actually work. Nothing should be dropped. I should not
press convert and then have to guess whether it ran, is running, was dropped, or what was processed at
all — and finishing should look like finishing, the way normal apps do."

The queue had a `running` flag and a `message`, and nothing else. After the tab was recreated, a pass that
finished and a pass that never started printed the same words. There was no stop at all: the button was
disabled while work was in flight, so "stop and resume" was theoretical.

**Decision.**
* **Stop is real and honest**: `requestStop()` sets a volatile flag that is checked *between* windows. A
  native whisper decode cannot be interrupted, so the button says **"Stop after this window"** and the
  state says **"stopping after the current window…"** until it actually stops. No screen claims a stop that
  did not happen.
* **Resume** is the same button once stopped, and the queue recomputes the pending windows from disk — so
  resuming never repeats work that is already text.
* **There are five states, not two**: `working` (with `window 2 of 3` and elapsed seconds), `done`,
  `stopped by you`, `failed` (with the engine's sentence), and `idle` (with the waiting count). One line,
  `State`, prints exactly which.
* **A receipt survives the app**: `TranscriptionRun` (time, converted, failed, parked, duration, whether the
  owner stopped it) is written to an encrypted JSON document at the end of every pass and shown as
  "Last run 12:31 · 4 converted · 1 failed · 0 parked · 87s".
* **Per-segment truth**: every row in the list now says `converted · fa`, `waiting`, `waiting · 1 failed
  try`, `parked after 3 failed tries`, or `audio expired`. The question "what was processed?" is answerable
  row by row instead of from a total.

## D-091 — The audio was three times too slow: sample rate, encoder context, and two clock bugs

**Where this came from.** A contributed investigation (`docs/asr/asr-fix-report.md`, patches applied as a
whole) reproduced the owner's complaint in a sandbox with the owner's own `ggml-large-v3-turbo-q8_0` model
and found the cause was **not** the model:

* `PcmCapture` asked `AudioRecord` for 16 kHz and then wrote `sampleRate = vad.sampleRate` — the rate it
  *wanted*, not the rate it got. Devices that answer a 16 kHz request with 48 kHz (Huawei among them) wrote
  three seconds of samples per second of speech. whisper does not turn one-third-speed audio into bad
  text; it turns it into a **confident different sentence**: the reference Persian sentence became
  `PYM JBZ` in the sandbox, and came back verbatim after resampling.
* `params.audio_ctx = 0` made whisper pad every clip to the full 30 s encoder window (1500 frames), so a
  3–25 s window paid up to ten times for silence: **30.4 s → 9.9 s** for one 6.5 s Persian clip, with equal
  or better text.
* The default **bilingual initial prompt made whisper repeat the sentence** on 2 of 6 measured clips — the
  prompt is decoded context, not an instruction.
* **Two clocks**: `startMs` was an offset into the recording session, but retention compared it with
  `System.currentTimeMillis()`, so every untranscribed segment looked seven days old and was **deleted at
  the next start**; and the Memory header formatted the same offset as a date, which is why transcripts
  showed 1970.

**Decision.** Apply all of it:
* `AudioRate` (new): `toWhisperRate()` decimates integer ratios (average, a crude but real low-pass) and
  interpolates everything else; `looksConsistent()` makes a rate/timestamp mismatch a logged error instead
  of nonsense text.
* `PcmCapture` uses `recorder.sampleRate`, sizes the VAD frame from it, resamples once on the way in, and
  writes `AudioRate.WHISPER_RATE` next to the segment. It logs `AUDIO recorder opened … deviceHz=…`.
* `whisper_jni.cpp` computes `audio_ctx` from the clip length (1.2× frames, floor 128, ceiling 1500).
* `initialPrompt` defaults to **empty**; the bilingual default is gone.
* `SegmentRecord.recordedAtEpochMs` / `TranscriptRecord.recordedAtEpochMs` carry the wall clock; retention
  ages by it, the Memory header prints it, and records from before the field exist are treated as fresh
  rather than expired (deleting someone's audio on an upgrade is worse than keeping it one period too long).
* VAD absolute threshold −45 dBFS instead of −38: a measured, correctly-transcribed Persian clip peaks at
  −42, and at −38 it counted as silence, which is the other way "nothing to convert" happened.

**Consequence.** Four different symptoms — wrong text, heat, "audio disappeared", "1970" — had four
different causes, and none of them was the model. The engine decision (whisper vs streaming vs cloud) stays
open; this makes whisper *correct* first.

## D-092 — recognition moves to the owner's own server (2026-12-09)

**Context.** After D-091 the phone's whisper was finally being fed the right audio, and the owner tried it
and reported: in the fast profile the same words come out **twice** (with errors), and in careful mode the
text is a *different sentence* with a passing resemblance — «چه خبر» arrives as «چه خاما». Both are what a
4-bit `large-v3-turbo` on four mobile cores does with a 3–12 second window of accented speech: not enough
audio, not enough compute, not enough noise rejection. No setting on the phone fixes that. The same upload
also exposed a second, unrelated bug: `bge-m3-q8_0.gguf` was imported as the **chat model**, llama.cpp
aborted on it and the app disappeared.

The owner's instruction was explicit: put something better, including noise reduction, on **his own
server**, offline or online makes no difference, use ready-made tools where they exist, and build the
small API needed to connect the app (`3.138.187.37`, root).

**Decision.**
* **A server engine, as a port.** `TranscriptionQueue` now holds `AsrEngine`, not `WhisperAsrEngine`, and
  `RemoteAsrEngine` (`app/speech/RemoteAsr.kt`) implements `AsrEngine` over an OpenAI-compatible
  `POST /v1/audio/transcriptions`. The queue's model requirement disappears when a server is configured;
  the pass label, the receipt and the log all print `model @ host` so "which engine ran" is never a guess.
* **No silent fallback.** If the server does not answer, the window fails with the server's own words and
  the audio stays pending. Falling back to phone whisper would reproduce exactly the text the owner has
  already stopped trusting.
* **The server is one container**: `faster-whisper` (CTranslate2, `int8` on CPU / `float16` on CUDA),
  high-pass + spectral noise reduction (DeepFilterNet3 when installed), level normalisation, `vad_filter`,
  `condition_on_previous_text=False`, temperature fallback, and a conservative Persian text cleaner that
  removes **identical consecutive sentences** (the "twice" bug) while leaving deliberate repetition alone.
* **Ready-made over home-made**: faster-whisper, noisereduce, DeepFilterNet, FastAPI/uvicorn; only the
  glue, the auth, the conditioning chain and the app-side client are ours.
* **`bge-m3` class of bug fixed at the source**: import now classifies with `guessKind()`, `setActiveLlm`
  refuses a non-LLM file, `ChatController` refuses it again before llama.cpp sees a path, and
  `ModelManager.reclassifyMislabeled()` repairs manifests written by older builds at startup.
* **Cleartext HTTP is allowed by manifest policy** (`network_security_config.xml`) because the server is
  an IP; `NetworkPolicy.Purpose.SPEECH_SERVER` is the single place that says this egress is permitted, and
  it is permitted only because the owner typed the address.

**Consequence.** The phone stops being the bottleneck and stops getting warm: it uploads a few hundred
kilobytes per window and waits. The cost is that recognition now depends on a machine being up, the audio
leaves the phone (to a machine the owner controls), and — the honest part — **the server code is written
and unit-tested (20 tests) but has never run on that host**, because this development sandbox can reach
only GitHub and PyPI. `install.sh` is designed to be run once, print every decision it makes, and prove
itself with `selftest.sh`; until that output exists, keep KI-46 open.

## D-093 — cloud chat, English repetition, and what the embedding model actually does (2026-12-09)

**Context.** Three things came back from the phone at once.
1. The local fix worked for Persian, but English still loops: «how are you» said once, written six times.
2. The owner asked when the embedding model starts working, and whether it can be scoped to specific
   Telegram chats.
3. He has his own Cloudflare Worker (`karin-ai.heminacearbi.workers.dev`) fronting `llama-3.3-70b` with a
   Karin-native chat route, and wants it usable as the **main model**. The speech server from D-092 was
   judged too weak and abandoned.

**Decision.**
* **`n_max_text_ctx = 0` in the JNI — and the reason is worth recording.** In the pinned whisper.cpp
  (v1.9.6) there is no `condition_on_previous_text` (the first attempt at this fix used it and the CI
  compiler rejected it, correctly). The rolling self-context lives inside `whisper_full`: while
  `n_max_text_ctx > 0`, every decoded segment is appended to `prompt_past1` and fed back as the prompt for
  the next one (`src/whisper.cpp`, the `prompt_past1.insert(...)` after each segment). The app had set
  `n_max_text_ctx = 16384` *to leave room for the initial prompt* — which switched on exactly the loop the
  owner heard. Zero disables it; the only cost is that `initial_prompt` no longer biases the decode, and
  D-091 already concluded the prompt caused repetition, so nothing of value is lost. Verified by compiling
  the JNI against the pinned headers locally.
* **`TranscriptCleaner`** (new, pure Kotlin, 9 unit tests): drops adjacent identical *segments* and
  *sentences*, collapses a phrase repeated at the tail, normalises Arabic code points to Persian, and
  **counts every removal** so the log line `repeatsRemoved=N` and the Record tab can say what changed.
  Narrow on purpose: emphasis («خیلی خیلی خوب», "very very good") and non-adjacent repetition survive.
* **Cloud chat as a port, not a special case.** `CloudLlmEngine : LlmEngine` speaks the worker's
  `/karin/v1/chat` (`system` + labelled `blocks` + `history` + `user`, SSE streaming, cancellable), and
  `ChatEngine` builds the request for both engines through the same `buildRequest`, so switching engines
  cannot silently change what the model is told. The system prompt now states which one is answering —
  the old "no network, no cloud" sentence would have been a lie.
* **No default key.** The repository is public; the key is a setting stored in the encrypted store. A
  cloud failure surfaces as a sentence from the worker (401 / 404 / 429 / timeout), never as a quiet
  fallback to the phone.
* **Embedding: unchanged scope, documented.** Vectors exist for **speech transcripts only**
  (`speech:<segmentId>`): new transcripts are embedded as they are written, the hourly worker backfills the
  rest, Status has a re-index action. Telegram messages are ranked by term overlap, not vectors — so
  "embedding for specific Telegram chats" is a real feature to build, not a switch: it needs one vector per
  message with a chat scope, a backfill over the TDLib store, and a filter in `rank()`.

**Consequence.** The main model can now be a 70B on a network the owner already pays for, with the phone
handling only the interface and the encrypted store. Two honest gaps: the cloud path has not run on the
device (no APK before this commit), and the Telegram semantic index does not exist yet (KI-51).

## D-094 — three decodes, an editable record, warm chats, and what "the AI decides" needs (2026-12-09)

**Context.** The app finally works: cloud chat answers, Persian transcription is usable. The owner's next
four requests, in his words: (1) the same audio should be transcribed three times under different conditions
and the best kept — automatically, or by hand when they differ a lot; (2) transcripts must be editable;
(3) Telegram should not be dumped into context wholesale — the assistant should be able to fetch a specific
chat when it wants, and a few people should stay "warm"; (4) it should tell voices apart.

**Decisions.**

* **Confidence becomes real, in the JNI.** `whisper_jni.cpp` now emits `logprob` (average token
  log-probability) and `nspeech` (no-speech probability) per segment. Without them, "which decode is best"
  would have been decided by string length, which is guesswork dressed as automation.
* **`SpeechScoring`** (pure Kotlin, 12 unit tests): three passes — as recorded, language locked, level
  normalised — scored `logprob − 1.5·noSpeech − 0.08·repeats`, with a trigram-similarity check that decides
  whether the passes *disagree*. Escalation is automatic only when the first decode is unconvincing (score
  below −0.75, no-speech above 0.4, or no confidence at all); `thorough` mode in the Record tab forces all
  three. Each extra pass is real battery, and D-089 established that heat without output is unacceptable.
* **The disagreements are kept, not discarded.** A transcript stores its alternatives plus a
  plain-language reason ("the passes disagree (58% overlap)"), and Memory offers them as a choice. A single
  decode is never marked uncertain.
* **Transcripts are editable, and edits are marked.** `edited = true` is the difference between what the
  model produced and what the owner vouched for; the semantic vector is rebuilt for the new text, because a
  search that still returns the corrected mistake is worse than no search.
* **Telegram: warm chats + mentioned chats, before tool calling.** Two deterministic paths into the prompt
  beyond term overlap: the people the owner marked "warm" (their newest three lines are always present) and
  a chat named in the question (its newest eight lines are fetched on the spot, and the context label says
  `(asked about)`). Warming implies selecting, so "always in context" and "never in a prompt" cannot both be
  true of one chat. The fully model-driven version — the assistant deciding to call `telegram.readChat` —
  needs a tool-calling loop against the cloud API and is recorded as KI-53 rather than half-built.
* **Diarization: not faked.** The `Diarizer` port stays unimplemented. Telling voices apart needs a speaker
  embedding model on the device (ECAPA-TDNN/TitaNet class, ~20 MB, plus a clustering pass) and an enrolment
  step for "this is me"; a threshold on pitch would produce confident nonsense about who said what, which is
  exactly the failure mode this project keeps removing. Recorded as the next speech milestone (KI-54).

**Consequence.** Better Persian/English text at a cost the owner controls; a record he can correct and can
see was corrected; and a Telegram path that is narrow on purpose. Still unverified on the device: all of
D-094, since no build containing it had run when it was written.

## D-095 — Telegram that looks like Telegram, and a finger that beats a ranking (2026-12-09)

**Context.** The Telegram tab worked and was unusable: a form asking for api credentials, two checkboxes per
row, a diagnostics wall always on screen, and messages rendered as timestamp-plus-paragraph. The owner's words:
«نحوه استفاده برنامه از اکانت تلگرام و UI که به یوزر نشون میده افتضاحه» — and his instruction was equally
specific: log in like Telegram, see chats like Telegram, open them like Telegram, but *limit* how much of it the
assistant sees, and let it work on one message in one chat.

**Decisions.**

* **Three panes, one purpose each.** Sign-in (phone → code → password, credentials folded away), chat list
  (avatar, title, last line, time), conversation (bubbles, day separators, own messages on the right). The
  diagnostics did not get deleted — they moved behind one word, because they were competing with the chat list
  for attention, not lacking information.
* **A limit, stated as a limit.** At most **five** chats are in memory at once, enforced in the controller with a
  sentence instead of a silent refusal. A list where everything is selected is the same as no selection: the
  model then answers from whatever happens to rank. Selection is a mode ("Select") with a count, not a checkbox
  per row.
* **Warm stays, but as a property of a chat** — visible in the list and toggled in the chat header. It means
  "this person's last few lines are always in context", and it is still separate from "in memory".
* **One message, worked on.** Tapping a bubble opens actions: *ask the assistant about this*, *draft a reply in my
  voice*, *copy*. Asking pins the message **plus two lines either side**, labelled `me:`/`them:`, with a stable
  id (`tg:<chat>:<from>-<to>`) so the answer can cite it. The owner's finger outranks retrieval — literally:
  pinned blocks are placed before anything ranked (`ChatEngine.buildContext`), and `distinctBy(id)` keeps them.
* **Cross-tab asking is one lambda.** `ChatController.askNow(question, pinned)` + a callback in
  `MainActivity` that switches tabs. No shared mutable session, no event bus: the chat input now lives on the
  controller so a question can arrive already written.
* **Own messages are drawn as own messages.** `is_outgoing` was dropped by the mapping; it is now stored, so a
  conversation reads as a conversation. Messages ingested before this change have no flag and show as incoming
  until they are fetched again — stated, not hidden.

**Consequence.** The tab can be handed to someone who knows Telegram without explanation, and the assistant's
access is narrower and more explicit than before. Still unverified: how it feels on the Pura 70, whether five is
the right number, and whether flood waits make "Fetch newest" feel stuck.

**Rejected.** Making it *exactly* Telegram (folders, reactions, media, drafts) — that is a client, and this is a
memory. Also rejected: sending messages on the owner's behalf; drafting is allowed, sending stays off (D-030).

## D-096 — Who is speaking: named voices, learned only from corrections (2026-12-09)

**Context.** The owner asked for speaker recognition — "himself or someone else" — as the thing that would make
the memory worth reading. The honest options were a neural speaker embedder (ECAPA-TDNN/TitaNet, tens of MB of
weights this repository cannot fetch) or nothing.

**Decision.** Nothing was faked, and something real was built:

* **A voice print from the audio that is already being deleted.** 13 mel-cepstral coefficients (mean + spread),
  median pitch and loudness, L2-normalised — 28 numbers (`VoiceFeatures`, pure Kotlin with its own radix-2 FFT
  and mel filterbank, 8 unit tests). It costs no extra battery: it is computed from the PCM the decoder already
  holds, seconds before that PCM is deleted.
* **Names come from the owner, never from the app.** `SpeakerBook` holds profiles built from named samples; a
  new window is labelled only when the best cosine similarity clears **0.92** *and* beats the runner-up by
  **0.03**. Otherwise the label is empty — because "unknown" is a fact and a wrong name is a lie about someone
  else's words.
* **Every guess is visibly a guess.** `speakerAuto = true`, shown as `Ali (auto)`, correctable in one tap; the
  correction teaches the profile (running mean, re-normalised) and updates a tally. The Memory header prints the
  tally — "voice labels right 80% of the time (8/10)" — so the accuracy claim has a denominator instead of
  enthusiasm.
* **Labels survive without audio.** The print is stored on the transcript, which is what makes renaming a
  month-old record still useful; the audio was deleted long before (D-067).

**Rejected.** Pitch thresholds as identity ("low voice = him") — a cold, a phone call and a room change all move
pitch more than they move a person. Also rejected: claiming this is diarization. It is *speaker labelling with
one enrolled voice at a time*, and the UI says so (KI-58).

**Consequence.** With two or three enrolled voices this separates "me" from "someone" well enough to be worth
reading, and it degrades honestly to "unknown" when it is not sure. A real embedding model remains the upgrade
path, and the store is shaped so swapping the print for one is a single function.

## D-097 — One palette, one navigation language (2026-12-09)

**Context.** The Telegram tab had been redesigned into something the owner recognises, and everything around it
still looked like the Material default: purple accents, cards that all shout at the same volume, and a bottom bar
whose six items were the first letters of their labels — **two of which were "M"**.

**Decision.** The palette the Telegram screen was already using becomes the app's (`KarinTheme`): deep ink, one
accent for anything actionable, muted grey for explanation, one red for failure. The bottom bar uses a distinct
glyph per tab. No new component library, no icon dependency: the change is a colour scheme and six characters,
because the problem was contrast and hierarchy, not decoration.

**Consequence.** Every existing screen inherits the new colours without being rewritten, which is what made this
a one-file change instead of a redesign of five screens. Screens that carry their own palette (Telegram) keep it —
it is the same palette, deliberately.

## D-098 — the decoder's own output was unreadable, and a sync that asked the wrong question (2026-12-11)

**Context.** The owner's log, first two windows after install: every transcription failed with
`Unexpected JSON token at offset 70: Expected end of the object or comma at path: $` on payloads that were, on
inspection, valid JSON (`{"lang":"en","segments":[{"t0":0,"t1":150,"text":" I'm going to go.,",…}]}`). The same
log showed the first Telegram sync firing **300 `400 CHAT_NOT_FOUND` errors in 200 ms** and storing 0 messages,
while two later per-chat fetches worked.

**Decisions.**

* **The wire format stops being JSON.** Line-and-tab (`lang\t…` then `t0\tt1\tlogprob\tnspeech\ttext`) has no
  escaping, no library and no R8 interaction, and the parser is 40 lines that a unit test can pin. Tabs and
  newlines inside a message become spaces. `WhisperWire` is a new object with 8 tests; it still reads the old
  JSON payload, because an upgrade that cannot open yesterday's record is not an upgrade. The reason is stated
  plainly in the code: the previous format failed on the phone, and which layer mangled it is not worth
  establishing when the format can be made unfailable.
* **`getChat` before `getChatHistory`.** TDLib answers `CHAT_NOT_FOUND` for a chat the client has not *loaded*,
  even when the id came from our own store — that is the whole explanation for the startup storm. `fetch()` now
  loads the chat first; a chat that still refuses is marked finished and logged once instead of being retried
  three times per sync forever.
* **The login sync stops trying to read the whole account.** With no explicit selection it now takes the twelve
  most recent chats, not all one hundred. "Sync everything on start" is how a phone produces 300 errors and no
  memory.

**Consequence.** Transcription should produce text again — **unverified on the device** until the owner runs the
next build (KI-60). The one thing this cannot fix is the model itself: `ggml-large-v3-turbo-q8_0` took
**87 seconds per window** in that log, for 1–2 s of audio (KI-61).

## D-099 — why the cloud model "had no access", and the first half of giving it some (2026-12-11)

**Context.** The owner told the model to read his chat with a specific person; it answered that it has no access,
and he concluded the private custom API should be enough. His `karin-worker.js` was then read line by line.

**What was actually wrong** (three separate things, none of them privacy):

1. **The app never offers the model anything to do.** `ChatController`/`CloudChat` send a system prompt, context
   blocks, history and the question. No tool definitions, and no code path that would execute a call if the model
   asked. `agent/` can execute tools, but it is not connected to the cloud path.
2. **The worker throws tools away.** In `karin-worker.js`, `karinParams()` never sets `params.tools` (so schemas
   are dropped), `karinMessages()` maps every non-assistant history entry — including `role:"tool"` — to plain
   user text, and the non-streaming reply returns only `text`, discarding `m.tool_calls` that
   `extractMessage()` already extracts.
3. **A private API key has nothing to do with capability.** Privacy decides who may call the endpoint; it says
   nothing about whether the model can see a Telegram chat. Only a tool bridge can, and the bridge has to run
   where the data is: on the phone.

**Decision (this half).** The worker is patched in three places — tools and `tool_choice` forwarded, `tool` and
assistant-`tool_calls` history entries preserved, and `tool_calls` returned in the JSON reply with
`finish_reason: "tool_calls"` — with the rule written into the code: **the worker forwards schemas and never
executes anything.** Verified offline by extracting the three functions and running them under `node`: tools
forwarded, tool history preserved verbatim.

**Decision (next half).** The app side needs the loop: send tools → receive `tool_calls` → execute locally
(`telegram.readChat`, `memory.search`) → send the results back → final answer. That is KI-53, and it is the next
milestone rather than something to claim now.

**Security.** The worker source contains a shared API key (`KARIN_KEY_DEFAULT`). The patched copy lives at
`server/karin-worker.patched.js` and is **git-ignored**; the key must never enter this repository, and it should
be rotated once, because the file has travelled through chat uploads.

## D-100 — the cloud model gets tools, and the owner holds the switch (2026-12-11)

**Context.** The owner corrected the record: *he* had not said the cloud model must not use tools — I had, in
D-099's framing. He now grants it explicitly: his private API, his worker, his data, and reading his own Telegram
is a core use case, not a sensitive one. The only thing he asked for is a switch, so permission is a decision he
makes rather than a hard-coded assumption.

**Decisions.**

* **The switch is the consent gate, and it is off until he says yes.** `CloudChat.tools`, a `Switch` in the cloud
  panel labelled "The assistant may use tools", with a sentence under it saying exactly what that means. It is
  stored with the rest of the cloud settings, encrypted; changing it writes a log line.
* **The phone executes, the worker forwards.** `CloudTools` defines three tools in code —
  `telegram_list_chats`, `telegram_read_chat`, `memory_search`. The worker only carries schemas out and calls
  back; it has no route to Telegram and never sees a chat id. `CloudToolRunner` validates arguments (JSON string
  from the model → typed map), clamps `limit` to 1–40, cuts results at 4 000 characters, and refuses any name not
  in the list.
* **Tool rounds are not streamed.** A tool request has to be complete before anything can run, so those rounds
  use the worker's non-streaming path; the answer appears when the round finishes, and the status line says
  `tool: telegram_read_chat` while it does. Three rounds maximum, after which the model is asked for prose with
  no tools at all — so a confused model still produces an answer rather than an apology.
* **Reading a chat the phone has never fetched is allowed, once.** `TelegramToolPort` reads stored messages, and
  if there are none it makes the same `getChatHistory` call the owner's own "Fetch newest" button makes (bounded
  to 50, flood-wait behaviour intact, one log line). It cannot send, delete, react, or reach a chat the account
  does not have.
* **The worker needed one more fix to make this possible.** `karinMessages` used to reject a request whose last
  message was not `user` — which is exactly what a tool round looks like. It now accepts a trailing `tool` turn.
  Verified with `node` on the three extracted functions: schemas forwarded, `role:"tool"` preserved, a tool-only
  round accepted, and no `tools` field leaking into a plain round.

**Consequence.** "Read my messages with Ali" now has a path: list chats → read that chat → answer, executed on the
phone. **Unverified on the device** — the loop and the worker half are tested offline only (KI-62). If Cloudflare's
llama does not honour `tools`, the model simply answers without calling one, and the log says `tools 0`.

**Security posture, unchanged where it matters.** The model can *ask*; the phone decides what exists to ask for;
every call is logged with its argument; nothing is executable, writable or sendable. The tool list is compiled in,
never fetched.

## D-101 — a help tool, and functions rich enough to be worth calling (2026-12-11)

**Context.** D-100 shipped three tools. The owner's reply was, in effect: *then make them good* — give the model
a help call so it does not get lost as the list grows, and make the functions do what he actually asks: who is
this person, what did we say, read my own messages, read one person's messages inside a group, and cope with
chats so long that a single answer cannot hold them.

**Decisions.**

* **`karin_help`, and one source of truth.** Every tool is declared once in `CloudTools.catalogue`; the JSON
  schemas, the help text and the dispatch are all generated from that list (`describeArgs` walks the schema).
  A help tool that is written by hand drifts the moment a seventh tool is added — this one cannot. It also
  takes `{"tool": "…"}` to describe a single tool, and answers a wrong name by listing the real ones.
* **Five Telegram functions, not one.** `telegram_list_chats` (with a `query` filter), `telegram_user_info`
  (id, type, stored count, date range, and — in a group — numeric sender ids with counts), `telegram_read_chat`
  with `from:"me"` / `from:<sender id>` and a `before` cursor, `telegram_search_messages` (one chat or all),
  and `memory_search` for everything that is not Telegram.
* **Long chats are paged, not truncated silently.** A read is capped at 60 messages and 6 000 characters; when
  lines are dropped the oldest go first (the question is almost always about the newest), and the answer ends
  with `older messages exist — call … with before=<id>`. Every line carries `[id N]`, which is what makes the
  cursor possible without a second tool. The model is told not to loop more than a few pages.
* **Senders are ids, not guessed names.** The store keeps `sender_id`, not display names, so `user_info` reports
  ids with counts and `read_chat` filters on them. Two-step (info → filter) is honest; inventing "Ali" from a
  numeric id would not be.
* **No `runBlocking` inside a coroutine.** An earlier draft cached chat metadata with `runBlocking`, which on the
  main thread is an ANR waiting for a slow store read. The metadata call is `suspend` and bounded instead.

* **Up front as well as on demand.** The system prompt on the tool path names the five abilities in one sentence
  and points at `karin_help`; the schemas travel with the request. Help is a fallback, not the first step.
* **The owner's chat selection still wins.** A chat he left out of the selection (D-080) never reaches the model
  through a tool; an empty selection (nothing chosen yet) means nothing is excluded, because refusing everything
  on a default would reproduce the "I have no access" answer this replaced.

**Consequence.** "پیامهای من با X را بخوان" and "در این گروه فلانی چه گفت" are now expressible with the tools that
exist, and a model that forgets the arguments can ask. Still unverified on the device (KI-62): the loop compiles
and its logic is unit-tested, but no real model has called it.

## D-102 — the external audit patch, applied with three deliberate exceptions (2026-12-11)

**Context.** The owner supplied `karin-669ff7c-repair.patch` (26 files, +1082/−217) produced by an outside
audit. It arrived without a compiler behind it: the bundle states plainly that Gradle, the Android SDK and a
device were not available. It was applied as delivered, then read back, and three things were not kept.

**Kept, because they fix real defects.**
* `TelegramStore.merge` keyed messages by `(chatId, id)`. It keyed by `id` alone, and Telegram message ids are
  per-chat — two groups could silently overwrite each other's messages.
* Edits (`updateMessageContent`) and deletions (`updateDeleteMessages`) now reach the store; chat titles follow
  `updateChatTitle`; `updateNewChat` no longer falls through to `Unit` (it was in the `else` branch's comment
  but never handled).
* Sync cursors (`newestLoadedMsgId`, `oldestLoadedMsgId`, `fullyBackfilled`, `floodWaitUntilMs`) persist, so a
  restart resumes instead of re-fetching; `getChatHistory` limits are clamped to TDLib's documented 100.
* `EncryptedJson` writes to a unique temp name under a per-document lock: two writers on one document used to
  collide on `$name.tmp`.
* Cloud: `https://` (or loopback) enforced for the endpoint, `CLOUD_CHAT` added to `NetworkPolicy`, arguments
  parsed through markdown fences and double-encoded strings, `JsonNull` no longer becomes the literal "null",
  and the owner's question is anchored into the tool round so round two still knows what was asked.
* `Consolidator.sameSlot`/negation: negation is matched on whole tokens (`no` no longer matches `know`,
  `نه` no longer matches `خانه`), and two different facts about the same person no longer merge into one slot.

**Not kept, and why.**
1. **TDLib's own databases stay off.** The patch set `use_message_database`/`use_chat_info_database` to `true`
   with `database_encryption_key: ""` — message text and chat metadata on disk, unencrypted, next to an
   encrypted store that promises exactly the opposite (D-053). The cold-start `CHAT_NOT_FOUND` it cites is
   already handled by loading the chat before reading history (D-095).
2. **The VAD segment still ends where the voice ended.** The patch charged the full 750 ms hangover to every
   segment — 600 ms of speech became a 1.4 s segment, and the comment explaining why that is wrong was deleted
   in the same hunk. Hysteresis, two-frame onset and the 85 Hz high-pass are kept.
3. **The tool sees only selected chats.** D-101 let an *empty* selection mean "nothing was excluded". The patch
   made it fail-closed, which is what D-080 actually says. Kept, because the written rule wins over my convenience
   default — the empty case now names the fix ("select a chat in Telegram") instead of inventing access.

**Consequence.** The patch changes the shell: Home / Memory / Record / Chats / Settings, with Telegram one tap
from Chats and Models plus the diagnostic log moved under Settings. Nothing here has been on the phone yet.

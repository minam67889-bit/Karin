# KNOWN_LIMITATIONS

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Purpose:** the honest list of what this product will *not* do well or at all. Every item here should eventually appear in the in-app "Limitations" screen — a user who discovers one of these themselves experiences it as a bug, and a bug in a product about trust is expensive.

Format: **What** · **Why** · **Impact** · **Mitigation / workaround** · **Revisit when**

---

## Platform

### L-01 — HarmonyOS NEXT (5.x) will not run this app
- **What:** upgrading the Pura 70 from HarmonyOS 4.x/EMUI 14.x to HarmonyOS NEXT removes the AOSP layer; standard APKs no longer install natively.
- **Why:** verified platform change (Wikipedia HarmonyOS 5 / vendor and user reports). Container routes (DroiTong/EasyAbroad) exist but are not a supported runtime for background services, Keystore semantics or native libraries.
- **Impact:** an OS update can make the product unusable on the target device, with no code fix available.
- **Mitigation:** state the supported OS window in-app and in release notes; block upgrade nagging; document export-before-upgrade so data is portable.
- **Revisit:** if Huawei ships an ArkTS/native path or a sanctioned Android-compat layer with documented service/keystore semantics. That would be a new product, not a port (ADR-0017).

### L-02 — Telegram sync may violate platform terms
- **What:** reading an account's full history programmatically sits in Telegram's "userbot" grey zone; aggressive sync can also trip anti-abuse heuristics.
- **Why:** policy, not engineering. Stage 2 cannot decide it.
- **Impact:** account limitation is a real risk; the feature could be prohibited.
- **Mitigation:** conservative default (recent-first, throttled), one-time clear warning, and a fallback architecture (manual export/import) that needs no credentials.
- **Revisit:** after legal review (D-022). If review says no, the product ships import-only.

### L-03 — No real-time message arrival when the app is closed
- **What:** no FCM (no GMS) and no Huawei Push integration; TDLib needs a live service. Messages arrive when the app (or its sync service) is running.
- **Why:** push requires Google/Huawei services the product deliberately avoids; FGS cannot run forever under OEM power management.
- **Impact:** the UI can show "last synced 2 h ago"; users expecting instant memory updates will notice.
- **Mitigation:** foreground-service sync with a visible notification while active; "sync now" shortcut; reliability-setup flow.
- **Revisit:** only if a local-only push mechanism appears (unlikely).

### L-04 — Key loss = data loss (by design)
- **What:** if the Keystore key is invalidated (biometric re-enrolment, factory reset, some OS updates), the encrypted database is unreadable.
- **Why:** that is what real encryption means; the alternative (recoverable keys) means a weaker guarantee.
- **Impact:** catastrophic without an export.
- **Mitigation:** optional passphrase layer, an explicit "create a recovery export" flow with forced acknowledgement, and a clear explanation at setup. Policy still open (D-023).
- **Revisit:** when D-023 is decided.

### L-05 — Recording third parties is legally constrained
- **What:** recording the non-public spoken word without consent is criminal in Germany (§201 StGB) regardless of who owns the phone; voiceprints are GDPR Art. 9 biometric data.
- **Why:** the app cannot obtain third-party consent; it can only record the user's attestation.
- **Impact:** the feature may be unusable in some contexts; the product must not encourage misuse.
- **Mitigation:** explicit attestation step, visible recording indicator, audio deleted by default, separate revocable voiceprint consent, per-chat/per-person "forget".
- **Revisit:** after legal review; possibly region-gate the feature.

### L-06 — Model licences are unverified
- **What:** Hugging Face was unreachable during research; the licence of any specific chat/ASR/embedding model has **not** been checked.
- **Why:** environment limitation, not a property of the models.
- **Impact:** release-blocking until each shipped model's terms are recorded and its licence file bundled.
- **Mitigation:** signed manifest lists `license_id`; the build fails if a listed model has no licence asset (`BUILD_AND_RELEASE.md` §8.4).
- **Revisit:** before the first public release.

---

## Hardware & performance

### L-07 — 4B models are at the edge of the budget
- **What:** a 4B Q4_K_M model plus 4k context uses ~2.8 GB; on a 12 GB phone that fits, but leaves little for other apps and heats the device.
- **Why:** Kirin 9010 is a 7 nm class SoC; sustained decode throttles.
- **Impact:** 4B is opt-in with warnings; sustained throughput may drop below the 8 tok/s target after ~10 min.
- **Mitigation:** 3B default, hardware-fit policy, `RuntimeGovernor` (threads/max tokens downshift), batch work only while charging.
- **Revisit:** after S-03/S-07 measurements; possibly a smaller quant (Q3_K_M) tier.

### L-08 — No GPU/NPU acceleration for the LLM
- **What:** v1 runs on CPU only.
- **Why:** no supported public path for third-party LLM compute on HarmonyOS 4.x in an APK; llama.cpp's Android story is CPU-first.
- **Impact:** throughput is roughly an order of magnitude below what a cloud model would give.
- **Mitigation:** modest context sizes, aggressive prompt trimming, cached summaries.
- **Revisit:** if a supported NNAPI/Hexagon-class path becomes usable from an APK on this device.

### L-09 — Background work is best-effort on Huawei
- **What:** aggressive power management can kill services and defer WorkManager jobs; users may need to enable autostart and disable battery optimisation.
- **Why:** OEM policy, and API 31 FGS background-start restrictions.
- **Impact:** long backfills and transcriptions may take hours or need the app open.
- **Mitigation:** reliability-setup flow, resumable jobs, progress UI, "continue in foreground" option.
- **Revisit:** per-OEM measurement (S-07).

### L-10 — No always-on listening or scheduled silent recording
- **What:** the app cannot listen continuously or start recording on a schedule.
- **Why:** background FGS start restrictions (API 31+), battery, and law.
- **Impact:** "ambient memory" is not a feature of this product.
- **Mitigation:** explicit user-initiated sessions; keyword spotting is available only while a session/service is active.
- **Revisit:** never on this platform generation.

---

## AI quality

### L-11 — A 3–4B model is noticeably weaker than cloud models
- **What:** extraction, reasoning and summarisation quality are materially below frontier models; some questions will get mediocre answers.
- **Why:** the whole premise (local, private) forces a small model.
- **Impact:** the assistant must be designed around correction, confirmation and citation rather than autonomous brilliance.
- **Mitigation:** constrained decoding, "suggest, user confirms" for memory, confidence display, quality gates.
- **Revisit:** as better small models appear (a model swap is a manifest change, not a rewrite).

### L-12 — Extraction can be confidently wrong
- **What:** even with quote verification, an inference from a real quote can be wrong.
- **Why:** statistical models.
- **Impact:** the user's memory graph may contain wrong items.
- **Mitigation:** `trust_class` display, confidence thresholds, conflict → `NEEDS_REVIEW`, user correction is first-class, `user_confirmed` items protected from auto-supersession.
- **Revisit:** continuously, via the quality gate.

### L-13 — Diarization accuracy on phone audio is unmeasured and likely modest
- **What:** speaker separation in noisy, overlapping, single-mic recordings may be poor (DER could exceed 25 %).
- **Why:** sherpa-onnx's Android diarization is batch clustering on embeddings; no on-device benchmark exists for these conditions.
- **Impact:** "who said what" may be unreliable; speaker ID may need enrolment and manual confirmation.
- **Mitigation:** anonymous clustering with manual correction, enrolment-only attribution at ≥0.8 confidence, overlap labelled `UNKNOWN`.
- **Revisit:** after S-06; if it fails, the feature is repositioned (D-024).

### L-14 — Search degrades without embeddings
- **What:** while embeddings are being (re)built, or if the embedder is unavailable, search is keyword-only.
- **Why:** by design (graceful degradation, ADR-0007/0008).
- **Impact:** recall drops for paraphrased questions.
- **Mitigation:** visible "semantic index building — N %" indicator; `REINDEX` job; hybrid ranking tested in both modes.
- **Revisit:** —

---

## Data & product scope

### L-15 — Single device, no sync between phones
- **What:** data lives on one phone; moving it means export → import.
- **Why:** multi-device requires an encrypted sync protocol (real cryptography work) and a server or peer transport, contradicting the brief.
- **Impact:** phone loss without an export = data loss.
- **Mitigation:** encrypted export/import, reminders, portable format.
- **Revisit:** as a separate product decision, with its own ADRs.

### L-16 — Telegram media is not ingested
- **What:** photos, videos, documents are metadata-only; voice notes are opt-in per chat.
- **Why:** storage, token cost, and the value of unlabelled media to a small model.
- **Impact:** memory built from Telegram is text-only.
- **Mitigation:** captions are ingested; voice notes can be transcribed on demand.
- **Revisit:** OCR/VLM ingestion when a small enough model exists (v2+).

### L-17 — The agent does very little
- **What:** eight tools, one of them (send message) disabled by default; no file access, no network, no shell, no plugins.
- **Why:** capability gating is the safety model (ADR-0010); every new tool is a new attack surface.
- **Impact:** it is not a general automation agent.
- **Mitigation:** read tools are broad (search/people/timeline), which covers most real personal-AI questions.
- **Revisit:** per-tool ADRs with red-team fixtures, not as config flags.

### L-18 — No cloud fallback for hard questions
- **What:** if the local model can't answer, the product does not offer "ask the cloud".
- **Why:** fixed decision; adding it would let one tap remove the entire value proposition.
- **Impact:** some questions go unanswered.
- **Mitigation:** honest "I don't have enough in your data" answers with what *was* found.
- **Revisit:** only as an explicitly separate, clearly-labelled product mode — and probably never.

---

## Documentation limitations of this stage

### L-19 — No measurements yet
- **What:** every performance number in these documents is a target/ceiling derived from architecture, **not** a device measurement.
- **Why:** Stage 2 is design; the platform forbids implementation.
- **Impact:** budgets may prove wrong in either direction.
- **Mitigation:** `IMPLEMENTATION_ROADMAP.md` makes spikes the gate for every dependent phase; budgets are re-issued with real numbers.
- **Revisit:** at the end of Phase S.

### L-20 — Three research questions remain unanswered by evidence
- **What:** TDLib local-DB cipher semantics (S-04), FTS5 presence in the SQLCipher artefact (S-02), and model licences (HF unreachable).
- **Why:** each needs a device/build check or network access the research sandbox did not have.
- **Impact:** three claims in the docs are marked `[X]`/`GATED` rather than asserted.
- **Mitigation:** they are the first three items of the spike plan; nothing depends on them being true today.
- **Revisit:** Phase S.

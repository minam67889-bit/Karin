# AUDIO_PIPELINE

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Scope:** consent, capture, VAD, segmentation, ASR, diarization, speaker enrolment/attribution, storage, retention, resumability, battery/thermal budgets.
**Related:** ADR-0004, ADR-0014, `DATA_MODEL.md` §3.4, `THREAT_MODEL.md` §5, `KNOWN_LIMITATIONS.md` L-03/L-05.

---

## 1. Verified component facts

| Fact | Evidence |
|---|---|
| sherpa-onnx ships Android demos for streaming ASR, 2-pass ASR, VAD, **VAD+ASR**, **speaker diarization**, **speaker identification**, keyword spotting, forced alignment, TTS — 17 projects, plus an AAR build recipe and an F-Droid reproducible-build guide | `sherpa-onnx/android/README.md`, `android/SherpaOnnxAar/README.md` `[V]` |
| Silero VAD ONNX models ship **inside** the MIT repo (`silero_vad.onnx`, `silero_vad_16k*.onnx`) | `silero-vad/src/silero_vad/data/` `[V]` |
| whisper.cpp has a full Android example but **no VAD and no diarization** | `whisper.cpp/examples/whisper.android` `[V]` |
| Diarization accuracy on single-mic phone audio is **not published for our conditions** | `[X]` — spike S-06 |

**Decision:** sherpa-onnx as the speech stack (ASR + VAD + diarization + speaker embeddings), MIT/Apache-2.0 only, model files pinned by hash. whisper.cpp remains a swap-in behind `AsrEngine` (ADR-0004).

---

## 2. Consent — the gate that cannot be bypassed

```mermaid
stateDiagram-v2
  [*] --> NoConsent
  NoConsent --> Consented: user grants (scope + expiry)
  Consented --> Recording: user starts (FGS mic)
  Recording --> Paused: interruption
  Paused --> Recording: resume
  Recording --> Captured: stop
  Captured --> Processing
  Processing --> Done
  Consented --> Revoked: user revokes
  Revoked --> NoConsent
  Done --> [*]: audio purged (default)
```

**Rules**
1. **Four separate consents** (never bundled): `MIC_RECORDING`, `VOICEPRINT` (biometric, GDPR Art. 9), `TELEGRAM_SYNC`, `MODEL_DOWNLOAD`. Each has its own `consent_record`, scope, and revocation.
2. **Recording requires a consent row that is currently valid** — checked at start, at each segment boundary, and before each ASR stage. A revoked consent stops the pipeline mid-flight.
3. **Third-party attestation** (this is the one that makes the product lawful to use, not merely polite): before the first recording of a session, the UI asks the user to confirm that participants have been informed. The attestation is stored (`consent_record.scope_json.thirdPartyAttested=true`) and shown in the recording indicator. **The app cannot obtain third-party consent; it records that the user did.** Legal review required (`KNOWN_LIMITATIONS.md` L-05).
4. **Visible, non-dismissible indicator** while recording (persistent notification + in-app banner). No "stealth" mode, no "hide the notification" setting.
5. **No automatic recording.** Background FGS starts are restricted on API 31+ and scheduled silent recording is explicitly out of scope (`SYSTEM_ARCHITECTURE.md` §10).

---

## 3. Capture

| Parameter | Value | Reason |
|---|---|---|
| Source | `AudioRecord` (`MIC`), `VOICE_RECOGNITION` source as fallback | `VOICE_RECOGNITION` applies less AGC/noise processing, which diarization prefers |
| Format | 16 kHz, mono, PCM 16-bit | minimum for ASR models; keeps Ring buffer and VAD cheap |
| Buffer | 4 × 20 ms ring (`AudioRecord` min buffer, bounded) | no allocations in the audio thread |
| Thread | dedicated `THREAD_PRIORITY_AUDIO` | jitter kills VAD quality |
| Encoding for storage | AAC-LC 32 kbps in an MP4 container (or raw PCM if transcription is immediate) | ~14 MB/hour, vs 115 MB/hour PCM |
| Encryption | Tink streaming AEAD, per-session DEK | written incrementally; **no plaintext temp file ever** |
| Interruptions | audio focus loss, phone call, screen off | handled as `Paused`; recording continues under FGS if the user chose "obtain exclusive audio focus" |

**Never:** record from a background `BroadcastReceiver`, record while another app holds the mic without telling the user, or apply noise suppression that would bias speaker embeddings (documented, since it changes diarization quality).

---

## 4. Pipeline stages

```
capture ──▶ VAD gate ──▶ segmenter ──▶ [encrypted blob]
                                │
                                ├─▶ ASR (streaming prefer, 2-pass if configured)
                                └─▶ diarization (post-hoc, on the full session)
                                          │
                    speaker labels ◀──────┘
                                │
                    attribution (enrolment match + user confirm)
                                │
                    transcript_segment rows ──▶ memory extraction ──▶ embeddings
                                │
                    summary (optional) ──▶ summary rows
                                │
                    [purge audio if retention=DELETE_AFTER_PROCESSING]
```

### 4.1 VAD gating
- Silero VAD (ONNX) on 30 ms frames, speech probability threshold 0.5 with 200 ms onset / 400 ms hangover.
- Produces `SpeechStart`/`SpeechEnd`; segments < 250 ms or > 60 s are split/merged by the segmenter.
- **Benefit:** ~70–85 % of a meeting's audio can be silence/noise; skipping it cuts ASR time and battery proportionally `[A — measure in S-06]`.

### 4.2 ASR
- **Implemented engine (D-063): whisper.cpp**, pinned at `v1.9.6` in `scripts/fetch-native.sh`, bound
  through `engine-speech/src/main/cpp/whisper_jni.cpp`. One `whisper_context` per session (loading a
  model costs hundreds of MB and seconds), `WHISPER_SAMPLING_GREEDY`, `no_context = true` because each
  segment is independent, and `language = "auto"` unless the caller knows better.
- **Multilingual only.** `*.en` models are refused at import: a Persian sentence fed to an English-only
  model does not degrade gracefully, it produces confident nonsense. The owner imports a
  `ggml-*.bin` (`base` for speed, `large-v3-turbo` for quality); nothing ships in the APK.
- Whisper needs 16 kHz mono; anything else is rejected rather than resampled badly, and clips under
  250 ms are not sent at all.
- Transcription is **not** on the capture path: `TranscriptionQueue` runs it as `Stage.TRANSCRIBE`
  jobs (D-072), and `SegmentSpool.markTranscribed` deletes the PCM in the same write that stores the
  text.
- Original plan (superseded): sherpa-onnx zipformer/paraformer. It exposed no advantage for
  mixed-language speech and would have added an AAR to trust.
- Output: text, `start_ms`/`end_ms`, `avg_logprob` (mapped to our confidence), detected language + confidence.
- **Two-pass policy:** streaming pass for live captions in the UI; offline second pass (higher accuracy) rewrites the segments before storage — because the stored transcript is what memory is built from, and accuracy there matters more than latency.

### 4.3 Diarization
- Runs **after** the session (or on large chunks), not streaming: sherpa-onnx's Android demo shows the segmentation+embedding+clustering pipeline, which is designed for batch `[V]`.
- Output: **anonymous speaker indices** (`speaker_anon` 0..n) with time ranges. Diarization never returns an identity.
- Overlap handling: segments with overlapping speech are labelled `UNKNOWN` rather than guessed.
- Speaker-count estimation: automatic with a max bound (default 8); user can correct post-hoc, which triggers re-clustering of that session only.

### 4.4 Speaker enrolment & attribution (the biometric boundary)
1. Enrolment is a **separate user action** with its own consent (`VOICEPRINT`): record ≥ 10 s of speech per person, extract embedding via `SpeakerEncoder`, store as `voiceprint` (Tink-encrypted, `model_id`+`dim` recorded).
2. Attribution runs `SpeakerEncoder.match()` per anonymous cluster; only `confidence ≥ 0.8` **and** a non-revoked voiceprint yields a proposal.
3. **Proposals are shown, not silently applied:** "Is Speaker 2 Ali?" → user confirm → `speaker_person_id` set with `speaker_confidence`. This is both a quality control and a legal one: identity association is a human decision on biometric evidence.
4. Revocation deletes the embedding and clears attribution links going forward; historical `speaker_person_id` values are retained only if the user opts to keep the transcript attribution (default: cleared, replaced with "Person (attributed) removed").

### 4.5 Summaries
Optional per session: a generated summary is a `summary(scope_kind='CONVERSATION')` row, always `INFERRED`, always labelled. Never merged into the transcript.

---

## 5. Retention (default: delete the audio)

| Setting | Behaviour |
|---|---|
| **Default** `DELETE_AFTER_PROCESSING` | On `status='TRANSCRIBED'`: delete blob, set `audio_blob_id=NULL`, `status='PURGED'`. Transcript stays. |
| `KEEP` (opt-in, per session or global) | Blob retained, encrypted, visible in the storage dashboard, deletable individually |
| Export | Only transcript + metadata by default; audio only if `KEEP` was chosen, and only with an explicit "include audio" switch |

**Why the default matters:** Stage 1 identified raw audio of third parties as the highest-risk asset (A3) and the one the product does not need after transcription. Deleting it by default removes most legal and breach exposure and cuts storage by ~14 MB/hour.

---

## 6. Resumability and crash safety

| Hazard | Design |
|---|---|
| Process killed while recording | Blob is appended + fsync'd every 2 s; `audio_session.status='RECORDING'` with `duration_ms` updated; on next start the session is offered for processing ("we found a recording from 14:32") |
| Killed during ASR | Segments committed in batches of 20 with `content_hash`; resume from last committed `idx` |
| Killed during diarization | Stage is atomic per session (recompute from scratch); cheap relative to ASR |
| Blob decrypt failure | Mark `FAILED(CORRUPT)`, keep the file for user export attempt, never silently drop |
| Storage full mid-recording | Pre-flight free-space check (≥ 30 min headroom); runtime check; graceful stop and keep partial |

**Journaling:** each session has one `job` row per stage (`TRANSCRIBE`, `DIARIZE`, `EXTRACT`), so the pipeline is observable and retryable from the UI ("retry transcription").

---

## 7. Resource budgets (Pura 70)

| Phase | CPU | Time (10 min audio) | Battery | Peak RSS added |
|---|---|---|---|---|
| Capture (AAC) | 1 core, ~2 % | real time | ~1.2 % | 20 MB |
| VAD | 1 core, ~5 % | ~0.1× RT | negligible | 15 MB (model 2 MB) |
| ASR (zipformer small) | 2–3 cores (background) | 3–5 min (RTF 0.3–0.5) `[target]` | ~4 % | 180 MB |
| Diarization | 2 cores | 30–90 s (RTF 0.05–0.15) `[target]` | ~1 % | 90 MB |
| Extraction (LLM, batch) | 2 threads | 20–60 s per 20 segments | ~2 % | 2.4 GB **only if no chat is active** |

**Scheduling rule:** ASR/diarization run with `requiresBatteryNotLow` and (by default) while charging or when the app is in the foreground. LLM extraction never coexists with a recording session or an active chat.

---

## 8. What cannot be done here (and is therefore documented, not attempted)

| Tempting feature | Why not |
|---|---|
| Always-on ambient recording | Platform (FGS background-start restrictions) + law + battery. Out of scope. |
| Recording phone calls | Android blocks call-audio capture for third-party apps; legally fraught. |
| Real-time multi-speaker diarization during a call | sherpa-onnx's Android diarization is batch-oriented; streaming diarization would need a different (unverified) model pipeline `[X]`. |
| Streaming ASR with <300 ms latency for live captions | possible with the streaming model, but accuracy is lower; offered as *live preview only*, with the offline second pass as the stored truth. |
| Automatic speaker naming without enrolment | Open-set identification needs a voiceprint per person; guessing names from content is unreliable and legally worse. |

---

## 9. Verification checklist (S-06 exit criteria)

1. 10-minute real recording → transcript with word/segment timestamps, RTF ≤ 0.5, no missing segments (compare against a manual count).
2. Diarization DER on 3 conditions (2-person call, 3-person table, street noise): record numbers; gate at ≤ 25 % DER for v1 usability on the first two, and **reposition the feature** if worse (`KNOWN_LIMITATIONS.md` L-03).
3. Enrolment → attribution: EER on 10 s samples measured; proposals only at ≥ 0.8 confidence; ≥ 90 % of proposals correct on the fixture, else raise the threshold.
4. Kill -9 at 30 s / 50 % ASR / during diarization → session recoverable in all three cases.
5. Retention: with `DELETE_AFTER_PROCESSING`, the blob file is gone and a byte-scan of the app data directory finds no fragment of the audio (sentinel).
6. Battery: 1 hour of mixed capture+ASR ≤ 7 %; thermal status never `SEVERE` during ASR.
7. Consent revocation mid-session stops the pipeline within one segment and writes an audit row.

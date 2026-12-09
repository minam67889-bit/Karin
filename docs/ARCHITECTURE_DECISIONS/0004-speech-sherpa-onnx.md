# ADR-0004 — sherpa-onnx for ASR/VAD/diarization/speaker-ID

**Status:** Accepted · 2026-12-09

## Context
Requirements: offline ASR with timestamps, VAD, diarization, speaker identification. Stage 1 verified that sherpa-onnx (Apache-2.0, active, release same day as the survey) ships Android demos for **all** of these — including `SherpaOnnxVadAsr`, `SherpaOnnxSpeakerDiarization`, `SherpaOnnxSpeakerIdentification`, `SherpaOnnxKws`, `SherpaOnnxForcedAlignment` — plus an AAR build recipe and an F-Droid reproducible-build guide. whisper.cpp (MIT) has a good Android ASR example but **no VAD and no diarization**. All accurate diarization toolkits (pyannote, NeMo, WeSpeaker, 3D-Speaker, SpeechBrain) are Python/PyTorch and cannot run on-device.

## Decision
Adopt sherpa-onnx as the speech stack (one AAR, four capabilities). Keep `AsrEngine`/`VadEngine`/`Diarizer`/`SpeakerEncoder` as separate ports so whisper.cpp (+Silero VAD + a future diarizer) remains a real swap. Use Silero VAD's ONNX model (MIT, in-repo) if we need VAD outside sherpa's binding.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| whisper.cpp + separate VAD + separate diarizer | loses diarization entirely without a Python/porting project; batch-window model awkward for continuous capture |
| Vosk (Apache-2.0) | Android support exists, quality below modern zipformer/Whisper, weaker diarization story |
| Moonshine (MIT code+models) | attractive licence, low latency, but English-centric and no diarization |
| Vosk/pyannote/NeMo combinations | Python-only or desktop-only |
| Cloud STT | violates the core requirement |

## Consequences
- One dependency owns three subsystems: concentration risk, mitigated by per-capability ports and by pinning the AAR by hash.
- ONNX Runtime arrives bundled; must verify only one ORT copy exists (S-01).
- Diarization accuracy on single-mic phone audio remains unmeasured → S-06, and the feature's positioning depends on it.
- Model files are a separate licence matter per language/model (`[X]`).

## Verification
S-06 exit criteria (`docs/AUDIO_PIPELINE.md` §9).

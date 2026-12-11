"""The recognition engine itself.

`faster-whisper` (CTranslate2) is used rather than whisper.cpp because it is 4–8× faster on CPU with
`int8` and handles batching, VAD and language detection without extra code. On a GPU it runs `float16`
and a 12-second Persian window comes back in well under a second, which is what makes the phone feel
instant.

Settings that matter for this owner, and why (all learned the hard way on the phone):

* `condition_on_previous_text=False` — the classic cause of a sentence repeated forever. The app's local
  whisper had the same failure; here it is off explicitly, not by default luck.
* `temperature=[0.0, 0.2, 0.4]` — falls forward only when the decode fails its own confidence checks,
  instead of accepting a bad decode or refusing the whole window.
* `vad_filter=True` with a 300 ms silence floor — silence is what whisper hallucinates on, and a window
  from this app can start with a second of it.
* `initial_prompt` empty by default. A bilingual prompt was measured to *cause* repetition (D-091); a
  single-language hint helps slightly and can be set with `INITIAL_PROMPT` if the owner ever wants it.
"""

from __future__ import annotations

import logging
import os
import time
from dataclasses import dataclass, field

import numpy as np

from . import text as textmod

log = logging.getLogger("karin-asr.engine")


@dataclass
class Segment:
    start: float
    end: float
    text: str

    def as_dict(self) -> dict:
        return {"start": round(self.start, 2), "end": round(self.end, 2), "text": self.text}


@dataclass
class Result:
    text: str
    language: str | None
    language_probability: float | None
    segments: list[Segment] = field(default_factory=list)
    model: str = ""
    duration_s: float = 0.0
    took_ms: int = 0
    quality: str = "careful"
    conditioning: dict = field(default_factory=dict)

    def as_dict(self) -> dict:
        return {
            "text": self.text,
            "language": self.language,
            "language_probability": None if self.language_probability is None else round(self.language_probability, 3),
            "duration": round(self.duration_s, 2),
            "model": self.model,
            "quality": self.quality,
            "took_ms": self.took_ms,
            "segments": [segment.as_dict() for segment in self.segments],
            "conditioning": self.conditioning,
        }


class FasterWhisperEngine:
    """Loads the model once and keeps it. Loading is slow and must not happen per request."""

    def __init__(
        self,
        model_name: str | None = None,
        device: str | None = None,
        compute_type: str | None = None,
        cpu_threads: int | None = None,
        download_root: str | None = None,
    ) -> None:
        self.model_name = model_name or os.environ.get("WHISPER_MODEL", "large-v3-turbo")
        self.device = device or os.environ.get("WHISPER_DEVICE", "auto")
        self.compute_type = compute_type or os.environ.get("WHISPER_COMPUTE", "")
        self.cpu_threads = cpu_threads or int(os.environ.get("CPU_THREADS", "0")) or max(1, (os.cpu_count() or 2) - 1)
        self.download_root = download_root or os.environ.get("MODEL_DIR", "/models")
        self.initial_prompt = os.environ.get("INITIAL_PROMPT", "").strip() or None
        self._model = None
        self._loaded_ms: int | None = None
        self.last_error: str | None = None

    # ── lifecycle ────────────────────────────────────────────────────────────

    @property
    def ready(self) -> bool:
        return self._model is not None

    @property
    def loaded_ms(self) -> int | None:
        return self._loaded_ms

    def resolved_device(self) -> tuple[str, str]:
        """(`cpu`|`cuda`, compute type). `auto` means: use the GPU when one is visible."""
        device = self.device
        if device == "auto":
            device = "cuda" if _cuda_available() else "cpu"
        compute = self.compute_type or ("float16" if device == "cuda" else "int8")
        return device, compute

    def load(self) -> None:
        from faster_whisper import WhisperModel

        device, compute = self.resolved_device()
        started = time.time()
        log.info("loading model=%s device=%s compute=%s threads=%s", self.model_name, device, compute, self.cpu_threads)
        self._model = WhisperModel(
            self.model_name,
            device=device,
            compute_type=compute,
            cpu_threads=self.cpu_threads,
            download_root=self.download_root,
        )
        self._loaded_ms = int((time.time() - started) * 1000)
        log.info("model ready in %s ms", self._loaded_ms)

    def warmup(self) -> None:
        """One second of silence, so the first real window does not pay for lazy initialisation."""
        if self._model is None:
            return
        try:
            silence = np.zeros(16_000, dtype=np.float32)
            list(self._model.transcribe(silence, language=None, beam_size=1, vad_filter=True)[0])
        except Exception as error:                      # pragma: no cover - warmup must never be fatal
            log.warning("warmup failed: %s", error)

    # ── recognition ──────────────────────────────────────────────────────────

    def transcribe(
        self,
        audio: np.ndarray,
        language: str | None = None,
        quality: str = "careful",
    ) -> Result:
        if self._model is None:
            raise RuntimeError("model is not loaded")
        quality = (quality or "careful").lower()
        started = time.time()
        options = {
            "language": None if language in (None, "", "auto") else language,
            "beam_size": int(os.environ.get("BEAM_FAST" if quality == "fast" else "BEAM_CAREFUL",
                                            "1" if quality == "fast" else "5")),
            "vad_filter": True,
            "vad_parameters": {"min_silence_duration_ms": 300, "speech_pad_ms": 200},
            "condition_on_previous_text": False,
            "temperature": [0.0] if quality == "fast" else [0.0, 0.2, 0.4],
            "no_speech_threshold": 0.6,
            "compression_ratio_threshold": 2.4,
            "initial_prompt": self.initial_prompt,
        }
        pieces, info = self._model.transcribe(audio, **options)

        collected: list[Segment] = []
        raw_texts: list[str] = []
        for piece in pieces:
            line = (piece.text or "").strip()
            if not line:
                continue
            raw_texts.append(line)
            collected.append(Segment(start=float(piece.start or 0.0), end=float(piece.end or 0.0), text=line))

        kept, dropped = textmod.drop_duplicate_segments(raw_texts)
        joined = " ".join(kept).strip()
        cleaned = textmod.clean(joined, getattr(info, "language", None))
        if dropped:
            cleaned.notes.append(f"{dropped} repeated segment(s) removed")

        # Keep the segment timings of what survived, so a long window still has structure.
        if cleaned.text and dropped == 0 and kept == raw_texts:
            segments = collected
        else:
            segments = [Segment(start=collected[0].start if collected else 0.0,
                                end=collected[-1].end if collected else 0.0,
                                text=cleaned.text)] if cleaned.text else []

        detected = getattr(info, "language", None)
        probability = getattr(info, "language_probability", None)
        return Result(
            text=cleaned.text,
            language=detected,
            language_probability=float(probability) if probability is not None else None,
            segments=segments,
            model=self.model_name,
            duration_s=float(getattr(info, "duration", 0.0) or 0.0) or (audio.size / 16_000.0),
            took_ms=int((time.time() - started) * 1000),
            quality=quality,
        )


class FakeEngine:
    """Used by the tests and by `--dry-run`: the API contract without a 3 GB download."""

    def __init__(self, text: str = "سلام، این یک آزمایش است.", model_name: str = "fake") -> None:
        self.text = text
        self.model_name = model_name
        self._loaded_ms = 0
        self.calls = 0

    @property
    def ready(self) -> bool:
        return True

    @property
    def loaded_ms(self) -> int | None:
        return self._loaded_ms

    def resolved_device(self) -> tuple[str, str]:
        return "cpu", "int8"

    def load(self) -> None:
        return None

    def warmup(self) -> None:
        return None

    def transcribe(self, audio: np.ndarray, language: str | None = None, quality: str = "careful") -> Result:
        self.calls += 1
        return Result(
            text=self.text,
            language=language or "fa",
            language_probability=0.99,
            segments=[Segment(0.0, audio.size / 16_000.0, self.text)],
            model=self.model_name,
            duration_s=audio.size / 16_000.0,
            took_ms=1,
            quality=quality,
            conditioning={"steps": ["fake"], "duration_s": audio.size / 16_000.0},
        )


def _cuda_available() -> bool:
    try:
        import ctranslate2

        return ctranslate2.get_cuda_device_count() > 0
    except Exception:
        return False

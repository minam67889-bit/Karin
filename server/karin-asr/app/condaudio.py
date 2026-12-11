"""Audio conditioning before recognition.

The owner's complaint was concrete: «چه خبر» came back as «چه خاما» from the phone, and Persian with any
room noise is where a small quantised model falls apart first. Two things help far more than a bigger
model alone, and both live here:

1. **noise reduction** — a stationary spectral estimate plus a high-pass at 70 Hz kills fan hum, the
   rumble of a phone lying on a table, and most of the broadband hiss that makes whisper guess consonants;
2. **level normalisation** — recognition degrades when the window is 30 dB too quiet, which is exactly
   what happens when the speaker is across the room.

Every step reports what it did in words, and every step is optional: if a dependency is missing the
pipeline says so and continues rather than refusing to transcribe.

This module is pure numpy/scipy so it can be unit-tested without the model, the GPU or a network.
"""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from dataclasses import dataclass, field

import numpy as np

TARGET_RATE = 16_000
# Speech energy below this is not speech; a phone on a table records a surprising amount of it.
HIGHPASS_HZ = 70.0
# -20 dBFS RMS is a comfortable level for whisper; anything quieter and the model starts guessing.
TARGET_RMS_DBFS = -20.0
PEAK_CEILING_DBFS = -1.0


@dataclass
class Conditioning:
    """What happened to the audio, in the order it happened."""

    steps: list[str] = field(default_factory=list)
    noise_profile_db: float | None = None
    rms_before_dbfs: float | None = None
    rms_after_dbfs: float | None = None
    duration_s: float = 0.0

    def note(self, what: str) -> None:
        self.steps.append(what)

    def as_dict(self) -> dict:
        return {
            "steps": self.steps,
            "duration_s": round(self.duration_s, 3),
            "noise_profile_db": None if self.noise_profile_db is None else round(self.noise_profile_db, 1),
            "rms_before_dbfs": None if self.rms_before_dbfs is None else round(self.rms_before_dbfs, 1),
            "rms_after_dbfs": None if self.rms_after_dbfs is None else round(self.rms_after_dbfs, 1),
        }


def dbfs(samples: np.ndarray) -> float:
    """RMS level of a float signal in dBFS. Silence is -120, not -inf, so it can be printed."""
    if samples.size == 0:
        return -120.0
    rms = float(np.sqrt(np.mean(np.square(samples.astype(np.float64)))))
    if rms <= 1e-12:
        return -120.0
    return 20.0 * float(np.log10(rms))


def to_float(samples: np.ndarray) -> np.ndarray:
    """Any integer PCM array to float32 in [-1, 1). No scaling of already-float input."""
    if samples.dtype == np.float32 or samples.dtype == np.float64:
        return samples.astype(np.float32)
    # 16-bit is what the app sends; the others are cheap to support and cost nothing.
    if samples.dtype == np.int16:
        return (samples.astype(np.float32) / 32768.0)
    if samples.dtype == np.int32:
        return (samples.astype(np.float32) / 2147483648.0)
    if samples.dtype == np.uint8:
        return (samples.astype(np.float32) - 128.0) / 128.0
    return samples.astype(np.float32)


def resample(samples: np.ndarray, source_rate: int, target_rate: int = TARGET_RATE) -> np.ndarray:
    """Polyphase resampling — the same idea the app uses, done properly on the server."""
    if source_rate == target_rate or samples.size == 0:
        return samples
    from math import gcd

    from scipy.signal import resample_poly

    divisor = gcd(int(source_rate), int(target_rate))
    up = int(target_rate) // divisor
    down = int(source_rate) // divisor
    return resample_poly(samples, up, down).astype(np.float32)


def highpass(samples: np.ndarray, rate: int = TARGET_RATE) -> np.ndarray:
    """Second-order Butterworth high-pass at [HIGHPASS_HZ]; removes DC and table rumble."""
    if samples.size < rate // 10:
        return samples
    from scipy.signal import butter, sosfilt

    sos = butter(2, HIGHPASS_HZ, btype="highpass", fs=rate, output="sos")
    return sosfilt(sos, samples).astype(np.float32)


def spectral_denoise(samples: np.ndarray, rate: int = TARGET_RATE) -> tuple[np.ndarray, Conditioning]:
    """Stationary spectral-gating noise reduction via `noisereduce`.

    `stationary=True` because a phone's noise floor is mostly stationary and the non-stationary mode
    eats quiet speech at the end of words — the very thing that makes «خبر» sound like «خاما».
    """
    info = Conditioning()
    try:
        import noisereduce as nr
    except Exception:                                   # pragma: no cover - depends on the image
        info.note("noise reduction unavailable (noisereduce not installed)")
        return samples, info
    if samples.size < rate // 2:
        info.note("clip too short for a noise estimate; noise reduction skipped")
        return samples, info
    try:
        # The quietest 10% of frames is a decent noise estimate for a short window.
        reduced = nr.reduce_noise(
            y=samples,
            sr=rate,
            stationary=True,
            prop_decrease=float(os.environ.get("DENOISE_STRENGTH", "0.85")),
            n_fft=512,
            win_length=512,
        )
        reduced = np.nan_to_num(reduced, nan=0.0, posinf=0.0, neginf=0.0).astype(np.float32)
        info.note("spectral noise reduction applied")
        return reduced, info
    except Exception as error:                          # pragma: no cover - defensive
        info.note(f"noise reduction failed ({type(error).__name__}); audio left as recorded")
        return samples, info


def deepfilter(samples: np.ndarray, rate: int = TARGET_RATE) -> tuple[np.ndarray, Conditioning]:
    """DeepFilterNet3 when the `deep-filter` binary is installed.

    It is a neural denoiser and markedly better than spectral gating on real rooms, but it is a heavy
    dependency (torch); the image installs it only when `INSTALL_DEEPFILTER=1`, and this function is a
    no-op otherwise so the two paths are interchangeable.
    """
    info = Conditioning()
    binary = shutil.which("deep-filter")
    if not binary or rate != 48_000:
        if binary is None:
            info.note("DeepFilterNet not installed; using spectral noise reduction")
        return samples, info
    with tempfile.TemporaryDirectory() as work:
        source = os.path.join(work, "in.wav")
        target = os.path.join(work, "out")
        os.makedirs(target, exist_ok=True)
        try:
            _write_wav(source, samples, rate)
            subprocess.run([binary, "--output-dir", target, source], check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=120)
            produced = os.path.join(target, os.listdir(target)[0])
            cleaned, _ = _read_wav(produced)
            if cleaned.size == 0:
                info.note("DeepFilterNet produced an empty file; keeping the original")
                return samples, info
            info.note("DeepFilterNet3 applied")
            return cleaned.astype(np.float32), info
        except Exception as error:                      # pragma: no cover - defensive
            info.note(f"DeepFilterNet failed ({type(error).__name__}); keeping the original")
            return samples, info


def normalise(samples: np.ndarray) -> tuple[np.ndarray, float, float]:
    """Push RMS towards [TARGET_RMS_DBFS] and keep the peak under [PEAK_CEILING_DBFS]."""
    before = dbfs(samples)
    if samples.size == 0:
        return samples, before, before
    peak = float(np.max(np.abs(samples)))
    if peak <= 1e-9:
        return samples, before, before
    # Never amplify more than 30 dB: on an all-silence window that would amplify noise into "speech".
    gain_db = max(-30.0, min(30.0, TARGET_RMS_DBFS - before))
    gain = 10.0 ** (gain_db / 20.0)
    out = samples * gain
    peak_after = float(np.max(np.abs(out)))
    ceiling = 10.0 ** (PEAK_CEILING_DBFS / 20.0)
    if peak_after > ceiling:
        out = out * (ceiling / peak_after)
    return out.astype(np.float32), before, dbfs(out)


def condition(
    samples: np.ndarray,
    rate: int,
    *,
    denoise: bool = True,
    impl: str | None = None,
) -> tuple[np.ndarray, Conditioning]:
    """The whole chain: float → high-pass → de-noise → normalise.

    Order matters. De-noising before normalisation means the noise estimate is made on the real level;
    normalising first would amplify the room and then remove a louder noise floor, which sounds better
    in a spectrogram and worse in transcription.
    """
    info = Conditioning()
    audio = to_float(np.asarray(samples))
    info.duration_s = audio.size / float(rate) if rate else 0.0
    if rate != TARGET_RATE:
        audio = resample(audio, rate)
        info.note(f"resampled {rate} Hz -> {TARGET_RATE} Hz")
    audio = highpass(audio)
    info.note("high-pass at 70 Hz")
    info.noise_profile_db = dbfs(audio)

    if denoise:
        choice = (impl or os.environ.get("DENOISE_IMPL") or "auto").lower()
        if choice in ("auto", "deepfilter"):
            audio, deep = deepfilter(audio, TARGET_RATE)
            info.steps.extend(deep.steps)
        if choice in ("auto", "spectral"):
            audio, spectral = spectral_denoise(audio, TARGET_RATE)
            info.steps.extend(spectral.steps)
        if choice == "off":
            info.note("noise reduction disabled")

    audio, before, after = normalise(audio)
    info.rms_before_dbfs = before
    info.rms_after_dbfs = after
    info.note(f"level {before:.1f} → {after:.1f} dBFS")
    return audio, info


def decode_wav(payload: bytes) -> tuple[np.ndarray, int, None]:
    """WAV bytes → (float32 samples, rate). Raises on anything that is not readable PCM."""
    import io
    import wave

    with wave.open(io.BytesIO(payload), "rb") as handle:
        rate = handle.getframerate()
        channels = handle.getnchannels()
        width = handle.getsampwidth()
        frames = handle.readframes(handle.getnframes())
    if width == 2:
        data = np.frombuffer(frames, dtype=np.int16)
    elif width == 4:
        data = np.frombuffer(frames, dtype=np.int32)
    elif width == 1:
        data = np.frombuffer(frames, dtype=np.uint8)
    else:
        raise ValueError(f"unsupported sample width: {width * 8} bits")
    samples = to_float(data)
    if channels > 1:
        samples = samples.reshape(-1, channels).mean(axis=1)
    return samples.astype(np.float32), rate, None


def _write_wav(path: str, samples: np.ndarray, rate: int) -> None:
    import wave

    pcm = np.clip(samples, -1.0, 1.0)
    pcm = (pcm * 32767.0).astype(np.int16)
    with wave.open(path, "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(rate)
        handle.writeframes(pcm.tobytes())


def _read_wav(path: str) -> tuple[np.ndarray, int]:
    import wave

    with wave.open(path, "rb") as handle:
        rate = handle.getframerate()
        frames = handle.readframes(handle.getnframes())
        width = handle.getsampwidth()
    if width == 2:
        data = np.frombuffer(frames, dtype=np.int16)
    elif width == 4:
        data = np.frombuffer(frames, dtype=np.int32)
    elif width == 1:
        data = np.frombuffer(frames, dtype=np.uint8)
    else:                                               # pragma: no cover
        data = np.zeros(0, dtype=np.int16)
    return to_float(data), rate

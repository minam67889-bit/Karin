"""The API contract, tested without a model, a GPU or a network.

This exists because the app prints the server's own words when something fails: if these responses drift,
the phone starts lying in a new way, and the owner has had enough of that.
"""

from __future__ import annotations

import io
import os
import wave

os.environ.setdefault("KARIN_TOKEN", "test-token")
os.environ["KARIN_ASR_DRY_RUN"] = "1"

import numpy as np
import pytest
from fastapi.testclient import TestClient

from app.main import app

AUTH = {"Authorization": "Bearer test-token"}


def wav_bytes(seconds: float = 1.0, rate: int = 16_000, tone: float = 220.0) -> bytes:
    frames = int(seconds * rate)
    t = np.arange(frames) / rate
    signal = (0.2 * np.sin(2 * np.pi * tone * t) * 32767).astype(np.int16)
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(rate)
        handle.writeframes(signal.tobytes())
    return buffer.getvalue()


@pytest.fixture()
def client():
    with TestClient(app) as test_client:
        yield test_client


def test_health_requires_a_token(client):
    assert client.get("/health").status_code == 401
    assert client.get("/health", headers={"Authorization": "Bearer wrong"}).status_code == 401


def test_health_reports_ready_and_model(client):
    response = client.get("/health", headers=AUTH)
    assert response.status_code == 200
    body = response.json()
    assert body["ready"] is True
    assert body["model"]


def test_transcription_returns_text_and_timings(client):
    response = client.post(
        "/v1/audio/transcriptions",
        headers=AUTH,
        files={"file": ("window.wav", wav_bytes(2.0), "audio/wav")},
        data={"language": "fa", "quality": "careful"},
    )
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["text"]
    assert body["segments"]
    assert body["conditioning"]["duration_s"] > 1.5
    # The header the phone logs, so "which model answered" is never a guess.
    assert response.headers["X-Karin-Model"]


def test_44k_audio_is_resampled_not_rejected(client):
    """A phone that records at 44.1 kHz must not produce a 3x-slow upload (the D-091 failure)."""
    response = client.post(
        "/v1/audio/transcriptions",
        headers=AUTH,
        files={"file": ("window.wav", wav_bytes(1.0, rate=44_100), "audio/wav")},
        data={"language": "fa"},
    )
    assert response.status_code == 200, response.text
    assert abs(response.json()["duration"] - 1.0) < 0.1


def test_empty_upload_is_a_400_with_a_reason(client):
    response = client.post(
        "/v1/audio/transcriptions",
        headers=AUTH,
        files={"file": ("empty.wav", b"", "audio/wav")},
    )
    assert response.status_code == 400
    assert "empty" in response.json()["detail"]


def test_garbage_audio_is_a_400_not_a_crash(client):
    response = client.post(
        "/v1/audio/transcriptions",
        headers=AUTH,
        files={"file": ("x.wav", b"not a wav at all", "audio/wav")},
    )
    assert response.status_code == 400


def test_text_response_format(client):
    response = client.post(
        "/v1/audio/transcriptions",
        headers=AUTH,
        files={"file": ("window.wav", wav_bytes(1.0), "audio/wav")},
        data={"response_format": "text"},
    )
    assert response.status_code == 200
    assert response.text.strip()

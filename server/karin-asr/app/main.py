"""Karin's speech server: one endpoint the phone understands, and a health check that tells the truth.

Design rules, all of them consequences of things that already went wrong on the phone:

* **The phone is never lied to.** `/health` reports `ready: false` until the model is actually loaded, so
  "the server is up but useless" cannot look the same as "ready".
* **Failures say why.** A wrong token is 401, a full queue is 503 with `Retry-After`, an audio the
  decoder cannot read is 400 with the reason — the app prints that reason verbatim in the Record tab.
* **One request at a time by default.** Two decodes on two vCPUs make both slower and the phone waits
  just as long; the queue is honest about being busy instead of pretending to be fast.
* **No audio and no text in the logs.** Bytes, duration, detected language and lengths only. The server
  holds the owner's voice; its log does not need to repeat it.

Run: `uvicorn app.main:app --host 0.0.0.0 --port 8080`
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import secrets
import time
from contextlib import asynccontextmanager
from typing import Annotated

import numpy as np
from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile
from fastapi.responses import HTMLResponse, JSONResponse, PlainTextResponse

from . import condaudio
from .asr import FakeEngine, FasterWhisperEngine, Result

log = logging.getLogger("karin-asr")

TOKEN = os.environ.get("KARIN_TOKEN", "").strip()
MAX_UPLOAD_BYTES = int(os.environ.get("MAX_UPLOAD_MB", "32")) * 1024 * 1024
MAX_PARALLEL = max(1, int(os.environ.get("MAX_PARALLEL", "1")))
QUEUE_WAIT_S = float(os.environ.get("QUEUE_WAIT_S", "45"))
STARTED_AT = time.time()

if not TOKEN:
    # Refusing to start is the safe failure: an open transcription endpoint on a public IP is an open
    # microphone for anyone who finds the port.
    raise SystemExit(
        "KARIN_TOKEN is empty — refusing to start an unauthenticated server. "
        "Set it in .env (install.sh does this for you).",
    )


DRY_RUN = os.environ.get("KARIN_ASR_DRY_RUN", "").lower() in ("1", "true", "yes")


@asynccontextmanager
async def lifespan(app: FastAPI):
    # `KARIN_ASR_DRY_RUN=1` starts the API with a fake engine: it is how the contract is tested on a
    # machine with no GPU, no model and no network, and how the owner can check reachability first.
    engine = FakeEngine() if DRY_RUN else FasterWhisperEngine()
    app.state.engine = engine
    app.state.ready = False
    app.state.load_error = None
    app.state.busy = asyncio.Semaphore(MAX_PARALLEL)
    app.state.transcribed = 0
    app.state.failed = 0

    async def prepare() -> None:
        try:
            # Loading downloads the weights on first run; that can take minutes and must not block the
            # event loop, or /health would be unreachable exactly when it is most needed.
            await asyncio.to_thread(engine.load)
            await asyncio.to_thread(engine.warmup)
            app.state.ready = True
            log.info("ready: model=%s", engine.model_name)
        except Exception as error:                      # pragma: no cover - depends on the machine
            app.state.load_error = f"{type(error).__name__}: {error}"
            log.error("model failed to load: %s", app.state.load_error)

    app.state.prepare = prepare
    task = asyncio.create_task(prepare())
    try:
        yield
    finally:
        task.cancel()


app = FastAPI(title="Karin ASR", version="1.0", lifespan=lifespan)


def require_token(authorization: Annotated[str | None, Header()] = None) -> None:
    """Bearer token, compared in constant time."""
    presented = ""
    if authorization and authorization.lower().startswith("bearer "):
        presented = authorization[7:].strip()
    if not presented or not secrets.compare_digest(presented, TOKEN):
        raise HTTPException(status_code=401, detail="invalid or missing bearer token")


def get_engine(request: Request):
    return request.app.state.engine


@app.get("/health")
async def health(request: Request, _: None = Depends(require_token)) -> JSONResponse:
    engine = request.app.state.engine
    device, compute = engine.resolved_device()
    body = {
        "status": "ready" if request.app.state.ready else "loading",
        "ready": bool(request.app.state.ready),
        "model": engine.model_name,
        "device": device,
        "compute": compute,
        "load_ms": engine.loaded_ms,
        "load_error": request.app.state.load_error,
        "uptime_s": round(time.time() - STARTED_AT, 1),
        "transcribed": request.app.state.transcribed,
        "failed": request.app.state.failed,
        "max_parallel": MAX_PARALLEL,
        "denoise": os.environ.get("DENOISE_IMPL", "auto"),
    }
    return JSONResponse(body, status_code=200 if request.app.state.ready else 503)


@app.post("/v1/audio/transcriptions")
async def transcriptions(
    request: Request,
    _: None = Depends(require_token),
    file: UploadFile = File(...),
    model: str = Form("whisper-large-v3"),
    language: str | None = Form(None),
    response_format: str = Form("json"),
    denoise: str = Form("true"),
    quality: str = Form("careful"),
    engine=Depends(get_engine),
):
    started = time.time()
    payload = await file.read()
    if not payload:
        raise HTTPException(status_code=400, detail="the uploaded file was empty")
    if len(payload) > MAX_UPLOAD_BYTES:
        raise HTTPException(
            status_code=413,
            detail=f"audio is {len(payload) // 1024} KB, the limit is {MAX_UPLOAD_BYTES // 1024} KB",
        )
    if not request.app.state.ready:
        raise HTTPException(
            status_code=503,
            detail=f"the model is still loading ({request.app.state.load_error or 'no error, just slow'})",
        )

    samples, rate, decode_error = _decode(payload)
    if decode_error:
        raise HTTPException(status_code=400, detail=decode_error)

    want_denoise = str(denoise).lower() not in ("0", "false", "off", "no")
    audio, conditioning = await asyncio.to_thread(
        condaudio.condition, samples, rate, denoise=want_denoise,
    )

    semaphore: asyncio.Semaphore = request.app.state.busy
    try:
        await asyncio.wait_for(semaphore.acquire(), timeout=QUEUE_WAIT_S)
    except asyncio.TimeoutError:
        raise HTTPException(
            status_code=503,
            detail=f"the server is busy with {MAX_PARALLEL} request(s); try again in a moment",
            headers={"Retry-After": "15"},
        )
    try:
        result: Result = await asyncio.to_thread(engine.transcribe, audio, language, quality)
    except Exception as error:
        request.app.state.failed += 1
        log.error("transcription failed: %s: %s", type(error).__name__, error)
        raise HTTPException(status_code=500, detail=f"recognition failed: {type(error).__name__}: {error}")
    finally:
        semaphore.release()

    request.app.state.transcribed += 1
    result.conditioning = conditioning.as_dict()
    result.model = engine.model_name
    took = int((time.time() - started) * 1000)
    log.info(
        json.dumps(
            {
                "event": "transcribed",
                "kb": len(payload) // 1024,
                "audio_s": round(conditioning.duration_s, 2),
                "took_ms": took,
                "chars": len(result.text),
                "lang": result.language,
                "quality": result.quality,
                "denoise": conditioning.steps,
            },
        ),
    )

    if response_format in ("text", "plain"):
        return PlainTextResponse(result.text)
    body = result.as_dict()
    body["server_model_requested"] = model
    headers = {
        "X-Karin-Model": engine.model_name,
        "X-Karin-Took-Ms": str(took),
        "X-Karin-Denoise": _ascii(",".join(conditioning.steps))[:200],
    }
    return JSONResponse(body, headers=headers)


@app.get("/", response_class=HTMLResponse)
async def index() -> str:
    """A page the owner can open in a browser to check the server without the phone."""
    return _PAGE


def _ascii(value: str) -> str:
    """HTTP headers are latin-1; a Persian note in a header would fail the whole response (found by test)."""
    return value.encode("ascii", "replace").decode("ascii")


def _decode(payload: bytes) -> tuple[np.ndarray, int, str | None]:
    """WAV first (what the app sends), then a raw-PCM fallback; anything else is a clear 400."""
    if payload[:4] == b"RIFF" and payload[8:12] == b"WAVE":
        try:
            return condaudio.decode_wav(payload)
        except Exception as error:
            return np.zeros(0, dtype=np.float32), 16_000, f"could not read the WAV: {error}"
    # A few bytes of tolerance for clients that label a raw PCM stream as a file.
    if len(payload) % 2 == 0 and len(payload) >= 3_200:
        samples = np.frombuffer(payload, dtype="<i2")
        return condaudio.to_float(samples), 16_000, None
    return np.zeros(0, dtype=np.float32), 16_000, "unsupported audio: send a 16 kHz mono WAV"


_PAGE = """<!doctype html>
<html lang="fa" dir="rtl"><meta charset="utf-8"><title>Karin ASR</title>
<style>
body{font-family:system-ui,sans-serif;max-width:40rem;margin:3rem auto;padding:0 1rem;line-height:1.7}
code,pre{background:#f2f2f2;padding:.15rem .35rem;border-radius:.3rem;direction:ltr;display:inline-block}
input,button{font:inherit;padding:.4rem .6rem;margin:.2rem 0}
</style>
<h1>سرور تشخیص گفتار کارین</h1>
<p>اگر این صفحه را می‌بینی، سرویس بالاست. برای آزمایش، یک فایل WAV با صدای فارسی انتخاب کن.</p>
<p>توکن: <code id="t">…</code> (در <code>.env</code> روی سرور)</p>
<input id="token" placeholder="KARIN_TOKEN" size="40"><br>
<input id="f" type="file" accept="audio/wav,audio/*">
<button onclick="go()">ارسال</button>
<pre id="out"></pre>
<script>
async function go(){
  const out=document.getElementById('out'); out.textContent='در حال ارسال…';
  const fd=new FormData(); fd.append('file', document.getElementById('f').files[0]);
  fd.append('language','fa'); fd.append('quality','careful');
  try{
    const r=await fetch('/v1/audio/transcriptions',{method:'POST',
      headers:{'Authorization':'Bearer '+document.getElementById('token').value},body:fd});
    const t=await r.text(); out.textContent=r.status+'\\n'+t;
  }catch(e){ out.textContent='خطا: '+e; }
}
</script>
</html>"""

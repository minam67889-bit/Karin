# Karin's speech server. One container, one model in RAM, one endpoint the phone understands.
#
# Why CPU-first: the owner's machine was reachable only by IP when this was written, so the image must
# work on a plain 2-vCPU box. `WHISPER_DEVICE=cuda` + the GPU override file switch it to float16 on a
# real GPU, where a 12-second window is decoded in a fraction of a second.
FROM python:3.11-slim

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PIP_NO_CACHE_DIR=1 \
    HF_HOME=/models \
    MODEL_DIR=/models

WORKDIR /srv

# ffmpeg: audio decoding fallbacks; curl: the container healthcheck.
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg curl \
 && rm -rf /var/lib/apt/lists/*

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY selftest.sh /usr/local/bin/selftest.sh

RUN useradd --uid 10001 --create-home karin \
 && mkdir -p /models \
 && chmod +x /usr/local/bin/selftest.sh \
 && chown -R karin:karin /models /srv
USER karin

EXPOSE 8080

# start-period is long on purpose: the first start downloads 1–3 GB of weights, and a healthcheck that
# gives up during a download teaches the operator to ignore healthchecks.
HEALTHCHECK --interval=30s --timeout=10s --start-period=1200s --retries=3 \
  CMD sh -c 'curl -fsS -H "Authorization: Bearer $KARIN_TOKEN" http://127.0.0.1:8080/health >/dev/null || exit 1'

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8080", "--workers", "1", "--proxy-headers"]

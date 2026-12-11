#!/usr/bin/env bash
# Proves the server works from this machine, without the phone.
#
#   ./selftest.sh                 → health only
#   ./selftest.sh sample.wav      → health, then a real transcription with timing (RTF)
#
# Exit code is 0 only when the model is ready *and*, if a file was given, the text came back non-empty.
set -euo pipefail
cd "$(dirname "$0")"
[ -f .env ] && { set -a; . ./.env; set +a; }
PORT=${LISTEN_PORT:-8080}
HOST="http://127.0.0.1:${PORT}"

health=$(curl -sS -m 10 -H "Authorization: Bearer ${KARIN_TOKEN:?run install.sh first}" "${HOST}/health" || true)
printf 'health: %s\n' "$health"
printf '%s' "$health" | grep -q '"ready":true' || { echo "not ready — logs: docker compose logs --tail 50"; exit 1; }

[ $# -ge 1 ] || { echo "no audio file given: health is fine, transcription is untested"; exit 0; }
file=$1
[ -f "$file" ] || { echo "no such file: $file"; exit 2; }
start=$(date +%s.%N)
response=$(curl -sS -m 300 -X POST "${HOST}/v1/audio/transcriptions" \
  -H "Authorization: Bearer ${KARIN_TOKEN}" \
  -F "file=@${file};type=audio/wav" -F "language=fa" -F "quality=careful")
end=$(date +%s.%N)
printf 'response: %s\n' "$response"
python3 - "$response" "$start" "$end" <<'PY'
import json, sys
body, start, end = sys.argv[1], float(sys.argv[2]), float(sys.argv[3])
try:
    data = json.loads(body)
except json.JSONDecodeError:
    sys.exit("the response was not JSON — see above")
text = data.get("text", "")
duration = float(data.get("duration") or 0)
wall = end - start
print(f"\ntext      : {text}")
print(f"detected  : {data.get('language')} ({data.get('language_probability')})")
print(f"audio     : {duration:.2f} s")
print(f"wall clock: {wall:.2f} s  → real-time factor {wall / duration:.2f}x" if duration else "")
print("conditioning steps:", ", ".join(data.get("conditioning", {}).get("steps", [])))
if not text.strip():
    sys.exit("empty transcript — the server answered but heard nothing")
PY

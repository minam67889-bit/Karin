#!/usr/bin/env bash
# How fast is this machine, really? Runs the same file through fast and careful and prints the factors.
#   ./bench.sh sample.wav
set -euo pipefail
cd "$(dirname "$0")"
[ $# -ge 1 ] || { echo "usage: ./bench.sh sample.wav"; exit 2; }
[ -f .env ] && { set -a; . ./.env; set +a; }
PORT=${LISTEN_PORT:-8080}
for quality in fast careful; do
  echo "── quality=$quality"
  ./selftest.sh "$1" >/dev/null 2>&1 || true
  curl -sS -o /tmp/karin-bench-$quality.json -w "  http=%{http_code} total=%{time_total}s\n" \
    -X POST "http://127.0.0.1:${PORT}/v1/audio/transcriptions" \
    -H "Authorization: Bearer ${KARIN_TOKEN}" \
    -F "file=@$1;type=audio/wav" -F "language=fa" -F "quality=$quality"
  python3 -c "import json;d=json.load(open('/tmp/karin-bench-$quality.json'));print('  text:',d.get('text','')[:120])" 2>/dev/null || true
done

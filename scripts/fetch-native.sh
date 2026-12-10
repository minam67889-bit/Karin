#!/usr/bin/env bash
# Fetches native dependencies at their pinned commits into native/. Idempotent.
# Pins are recorded in DEPENDENCIES.md §1 and DECISIONS.md D-030.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p native

clone_pin() { # name, url, commit
  local name="$1" url="$2" commit="$3"
  if [ -d "native/$name/.git" ]; then
    echo "[$name] present, checking out $commit"
    git -C "native/$name" fetch --quiet origin "$commit" 2>/dev/null || true
    git -C "native/$name" checkout --quiet "$commit"
  else
    echo "[$name] cloning $url"
    git clone --quiet --filter=blob:none "$url" "native/$name"
    git -C "native/$name" checkout --quiet "$commit"
  fi
  echo "$commit" > "native/$name.commit"
  echo "[$name] at $(git -C "native/$name" rev-parse --short HEAD)"
}

clone_pin llama   https://github.com/ggml-org/llama.cpp 5e01c729d7460409158a8b3c7e97c2056106d4de
clone_pin hnswlib https://github.com/nmslib/hnswlib    ca426729609b3221563047ceb269cc1213e0d376
# Speech: multilingual only (D-063). Pinned because whisper.cpp's full-params struct is not stable.
clone_pin whisper.cpp https://github.com/ggml-org/whisper.cpp 96ec4d9823e9d0211944172da35f9f29134af990

echo "Done. Rebuild with: gradle :engine-llm:assembleDebug :engine-speech:assembleDebug -Pkarin.native=true"

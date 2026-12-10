#!/usr/bin/env bash
# Compile the JNI bridges against the *real* upstream headers of the exact pins they will link
# against. The Kotlin compile job cannot see these files, and the APK job is opt-in, so without this
# a broken JNI signature would only surface in a release build (D-075).
#
# This is a syntax/type check, not a link check: it proves the C++ and the header agree, not that the
# static library loads. Linking is proved by the APK job.
set -euo pipefail

cd "$(dirname "$0")/.."

WHISPER_SHA=96ec4d9823e9d0211944172da35f9f29134af990     # whisper.cpp v1.9.6 (scripts/fetch-native.sh)
LLAMA_SHA=5e01c729d7460409158a8b3c7e97c2056106d4de      # llama.cpp (scripts/fetch-native.sh)
TDLIB_TAG=v1.8.71                                          # .github/workflows/tdlib.yml
CACHE="${KARIN_JNI_HEADERS:-$PWD/build/jni-headers}"

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

fetch() { # fetch <repo> <path> <ref> <dest>
  local url="https://raw.githubusercontent.com/$1/$3/$2"
  if [ -n "${GITHUB_TOKEN:-}" ]; then
    curl -fsSL -H "Authorization: Bearer $GITHUB_TOKEN" "$url" -o "$4"
  else
    curl -fsSL "$url" -o "$4"
  fi
}

mkdir -p "$work/whisper" "$work/td/telegram"
if [ -d "$CACHE/whisper" ] && [ -f "$CACHE/td/telegram/td_json_client.h" ] && [ -f "$CACHE/llama/llama.h" ]; then
  cp -r "$CACHE/." "$work/"
else
  for h in whisper.h ggml.h ggml-cpu.h ggml-backend.h ggml-alloc.h ggml-opt.h; do
    fetch ggml-org/whisper.cpp "ggml/include/$h" "$WHISPER_SHA" "$work/whisper/$h" 2>/dev/null ||
      fetch ggml-org/whisper.cpp "include/$h" "$WHISPER_SHA" "$work/whisper/$h"
  done
  mkdir -p "$work/llama"
  for h in llama.h ggml.h ggml-cpu.h ggml-backend.h ggml-alloc.h ggml-opt.h gguf.h; do
    fetch ggml-org/llama.cpp "ggml/include/$h" "$LLAMA_SHA" "$work/llama/$h" 2>/dev/null ||
      fetch ggml-org/llama.cpp "include/$h" "$LLAMA_SHA" "$work/llama/$h"
  done
  fetch tdlib/td td/telegram/td_json_client.h "$TDLIB_TAG" "$work/td/telegram/td_json_client.h"
  printf '#pragma once\n#define TDJSON_EXPORT\n' > "$work/td/telegram/tdjson_export.h"
  mkdir -p "$CACHE" && cp -r "$work/." "$CACHE/"
fi

CXX=${CXX:-g++}
FLAGS=(-std=c++17 -fsyntax-only -Wall -Wextra -Wno-unused-parameter -Wno-deprecated-declarations -I scripts/jni-stub)

status=0
check() { # check <label> <file> <include-dir> <define>
  if "$CXX" "${FLAGS[@]}" -I "$3" -D "$4" "$2"; then
    echo "ok   $1"
  else
    echo "FAIL $1"
    status=1
  fi
}

check "whisper JNI (real)" engine-speech/src/main/cpp/whisper_jni.cpp "$work/whisper" "KARIN_WHISPER_REAL=1"
check "whisper JNI (stub)" engine-speech/src/main/cpp/whisper_jni.cpp "$work/whisper" "KARIN_WHISPER_REAL=0"
check "tdjson JNI (real)" app/src/main/cpp/td_json_jni.cpp "$work" "KARIN_TDLIB_REAL=1"
check "tdjson JNI (stub)" app/src/main/cpp/td_json_jni.cpp "$work" "KARIN_TDLIB_REAL=0"
check "embedding JNI (real)" engine-llm/src/main/cpp/embed_bridge.cpp "$work/llama" "KARIN_LLAMA_REAL=1"
check "embedding JNI (stub)" engine-llm/src/main/cpp/embed_bridge.cpp "$work/llama" "KARIN_LLAMA_REAL=0"

exit "$status"

#!/usr/bin/env bash
# Builds the sherpa-onnx AAR from the pinned tag (v2.0.4, db3f67ad...).
# Requires the Android NDK + cmake and network access to the pinned sources; cannot run in a
# sandbox without them (KNOWN_ISSUES KI-01). Kept here so the step is reproducible, not folklore.
set -euo pipefail
cd "$(dirname "$0")/.."
PIN=db3f67ad53a27f3ac1996c7bb16b947d1f5f674a
DEST=native/sherpa-onnx
mkdir -p native

if [ ! -d "$DEST/.git" ]; then
  git clone --quiet https://github.com/k2-fsa/sherpa-onnx "$DEST"
fi
git -C "$DEST" checkout --quiet "$PIN"
echo "sherpa-onnx at $(git -C "$DEST" rev-parse --short HEAD)"
echo
echo "sherpa-onnx ships an official Android AAR build script:"
echo "  cd $DEST/android/SherpaOnnxAar && ./build.gradle aar"   # see upstream docs
echo "This script intentionally stops here: the upstream build needs the NDK/CMake toolchain,"
echo "and a half-built AAR must never be committed. Record the produced .aar path in"
echo "engine-speech/libs/ and the SHA-256 in DEPENDENCIES.md."

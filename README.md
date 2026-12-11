# Karin

Fully independent, local-first **Android Personal AI** — on-device LLM, encrypted personal memory,
Telegram sync, consented audio transcription, and a permission-gated local agent.

Target device: Huawei Pura 70 (Android 12 / API 31 AOSP base, arm64, 12 GB, no GMS).

## Current stage

**Stage 3 — implementation. M1 (Android foundation) is IN_PROGRESS.**

The project skeleton, module boundaries and the pure-Kotlin cores are in the tree, but **nothing has
been compiled yet and there is no APK**: this workspace has no JDK, Gradle, Android SDK/NDK or Maven
access. That limitation is recorded, not glossed over — see `TEST_RESULTS.md` (TR-00) and
`KNOWN_ISSUES.md` (KI-01).

| File | What it holds |
|---|---|
| [`PROJECT_STATUS.md`](PROJECT_STATUS.md) | milestone table (M1–M8), what exists, what is verified, what blocks what |
| [`IMPLEMENTATION_LOG.md`](IMPLEMENTATION_LOG.md) | chronological build log with per-step "verified / not executed" notes |
| [`TEST_RESULTS.md`](TEST_RESULTS.md) | every test ID with EXECUTED / NOT_EXECUTED / BLOCKED and evidence |
| [`KNOWN_ISSUES.md`](KNOWN_ISSUES.md) | KI-01…KI-13 with severity and mitigation |
| [`SECURITY_FINDINGS.md`](SECURITY_FINDINGS.md) | static security review of the M1 code and manifest |
| [`DECISIONS.md`](DECISIONS.md) | all decisions and rejected options (D-001…D-049) |
| [`KNOWN_LIMITATIONS.md`](KNOWN_LIMITATIONS.md) | what this product will not do, and why |
| [`docs/README.md`](docs/README.md) | the architecture set (15 documents + 17 ADRs) |
| [`research/README.md`](research/README.md) | Stage 1 evidence |

## Speech server (optional, recommended)

Recognition can run on the owner's own machine instead of the phone — better model, noise reduction, and
no heat on the device. Everything needed is in [`server/karin-asr/`](server/karin-asr/README.fa.md)
(FastAPI + faster-whisper, Docker, `install.sh`, `selftest.sh`, 20 unit tests). The phone side is the
"Recognition server" card in the Record tab (D-092).

## Build it

```bash
# 1. Check whether this machine can build Karin at all
./scripts/verify-toolchain.sh

# 2. One-time: generate the wrapper (the jar is not committed — KI-06)
gradle wrapper --gradle-version 8.11.1

# 3. JVM unit tests (the 83 tests currently written)
./gradlew test

# 4. Debug APK
./gradlew :app:assembleDebug

# 5. Native code (optional until S-01): fetch pinned sources, then build the engine
./scripts/fetch-native.sh
./gradlew :engine-llm:assembleDebug

# 6. Structural checks that need no toolchain
./scripts/check-invariants.sh
./scripts/check-docs.py
```

Requirements: JDK 17, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, Gradle 8.11.1.
`

## Short form of the architecture

Kotlin + Compose, single process, one SQLCipher database as the only source of truth, llama.cpp (GGUF,
grammar-constrained) behind an engine port, sherpa-onnx for speech, TDLib built from a pinned commit,
hnswlib vectors inside the same encrypted DB, and a closed tool set gated by capabilities and
confirmation. No cloud, no telemetry, no network path outside Telegram and model downloads.

## Status of the numbers

Every performance figure in these documents is a **target or ceiling**, not a measurement. Hugging Face
was unreachable during research, so **model-weight licences are unverified**. Both facts are tracked in
`KNOWN_LIMITATIONS.md` and gated in `docs/IMPLEMENTATION_ROADMAP.md`.

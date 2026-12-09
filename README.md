# Karin

Fully independent, local-first **Android Personal AI** — on-device LLM, encrypted personal memory,
Telegram sync, consented audio transcription, and a permission-gated local agent.

Target device: Huawei Pura 70 (Android 12 / API 31 AOSP base, arm64, 12 GB, no GMS).

## Current stage

**Stage 2 complete — architecture documented, implementation not started (by design).**

- [`PROJECT_STATUS.md`](PROJECT_STATUS.md) — where the project stands, what is verified, what blocks what
- [`docs/README.md`](docs/README.md) — the architecture set (product spec, system architecture, module
  boundaries, data model, memory engine, AI runtime, Telegram, audio, agent security, threat model,
  dependencies, build/release, test strategy, roadmap, 17 ADRs)
- [`DECISIONS.md`](DECISIONS.md) — every decision, open question and rejected option
- [`KNOWN_LIMITATIONS.md`](KNOWN_LIMITATIONS.md) — what this product will not do, and why
- [`research/README.md`](research/README.md) — Stage 1 evidence (landscape, comparison, evaluation,
  security review, open questions)

## Short form of the architecture

Kotlin + Compose, single process, one SQLCipher database as the only source of truth, llama.cpp (GGUF,
grammar-constrained) behind an engine port, sherpa-onnx for speech, TDLib built from a pinned commit,
hnswlib vectors inside the same encrypted DB, and a closed tool set gated by capabilities and
confirmation. No cloud, no telemetry, no network path outside Telegram and model downloads.

## Status of the numbers

Every performance figure in these documents is a **target or ceiling**, not a measurement. Hugging Face
was unreachable during research, so **model-weight licences are unverified**. Both facts are tracked in
`KNOWN_LIMITATIONS.md` and gated in `docs/IMPLEMENTATION_ROADMAP.md`.

# ADR-0002 — llama.cpp as the LLM runtime (with a LiteRT-LM bake-off gate)

**Status:** Accepted, gated on spike S-03 · 2026-12-09

## Context
Fixed decision: llama.cpp + 3–4B quantized GGUF. Stage 1 verified: MIT licence; `examples/llama.android` with `InferenceEngine`/`AiChat`, GGUF metadata reader and token `Flow`; native OpenAI-style function calling with per-model format handlers (`docs/function-calling.md`); GBNF and `llguidance` constrained decoding; demo `minSdk 33` and **only `arm64-v8a`/`x86_64`** (CMake `FATAL_ERROR` otherwise). The only credible competitor is **LiteRT-LM** (Apache-2.0, Kotlin API, GPU/NPU, tool use, Google production use).

## Decision
llama.cpp via JNI behind the `LlmEngine` port. `.gguf` models, Q4_K_M default, 3B tier default / 4B on ≥11 GB RAM. No GPU/NPU offload in v1. LiteRT-LM remains a build-flavour-swappable alternative, decided by S-03 numbers.

## Alternatives considered
| Alternative | Why not chosen (now) |
|---|---|
| LiteRT-LM | genuine contender; narrower model catalogue, Bazel-first build, `.litertlm` bundle pipeline; **adopted as the challenger in S-03, not as a second runtime** |
| MNN (MnnLlmChat, Apache-2.0) | strong, but GGUF is our fixed format and MNN's ecosystem is MNN-format centric |
| ExecuTorch (BSD) | PyTorch toolchain weight; weaker GGUF story |
| ONNX Runtime GenAI | mobile LLM support less mature than the speech/embedding use we keep ORT for |
| Running both llama.cpp and LiteRT-LM | doubles native surface and APK size for no user benefit |

## Consequences
- Must lower `minSdk` from the demo's 33 to 31 and verify on API 31 (driver S-03) — an unverified assumption until then.
- 32-bit ARM is unsupported in the demo build; release ships `arm64-v8a` only, consistent with ADR-0017.
- KleidiAI/i8mm benefit on Kirin 9010 is unknown; if absent, fall back to plain NEON quantized matmul and re-baseline the tok/s budget.
- Tool-call reliability depends on our own grammar generation (tested in JVM), not on prompt wording.

## Verification
S-03 exit criteria in `docs/AI_RUNTIME.md` §9, and a written comparison table added to this ADR before Phase 2 code lands.

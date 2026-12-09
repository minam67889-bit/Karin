# Research — Stage 1: Landscape, Comparison, Evaluation

**Scope:** open-source building blocks for a fully independent, local-first Android Personal AI.
**Snapshot date:** 2026-12-09. All repository facts came from the GitHub REST API and direct file inspection on that date; raw metadata in `data/repos.tsv`.
**Constraint to remember:** this stage produced **no application code** and **no benchmarks**. Hugging Face was unreachable from the research environment, so **model-weight licences are unverified** and every model-level claim is marked as such.

## Documents

| File | Read it for |
|---|---|
| [`PROJECT_LANDSCAPE.md`](PROJECT_LANDSCAPE.md) | Per-subsystem survey of ~60 projects: repo, licence, languages, verified Android evidence, implemented vs planned, dependencies, privacy, reuse, risks. Includes explicit verdicts on **Mycelia**, **Screenpipe**, **Serenity/Sentient**, **TDLib**, **llama.cpp**, **sherpa-onnx**. |
| [`PROJECT_COMPARISON.md`](PROJECT_COMPARISON.md) | Weighted 8-criterion matrices per sub-system, licence-compatibility matrix, maintenance-risk board, consolidated shortlist. |
| [`COMPONENT_EVALUATION.md`](COMPONENT_EVALUATION.md) | Reuse ledger (what to take / what to leave), ABI & native-surface strategy, module seams, data-plane coverage, build-vs-buy, top integration risks. |
| [`SECURITY_AND_PRIVACY_REVIEW.md`](SECURITY_AND_PRIVACY_REVIEW.md) | Assets, adversaries, 13 controls, consent & biometric reality, Telegram-specific risk, licence hygiene, residual risks, testable security acceptance criteria. |
| [`OPEN_QUESTIONS.md`](OPEN_QUESTIONS.md) | 17 open questions, 8 time-boxed spikes with pass criteria, and the list of claims already closed by evidence. |

## Recommendation (short form)

**Native Kotlin/Compose app; four permissively-licensed native components; everything domain-specific written in-house.**

| Subsystem | Foundation | Licence |
|---|---|---|
| LLM inference | **llama.cpp** (GGUF, GBNF/llguidance, native function calling) — challenge with **LiteRT-LM** in Spike-1 | MIT / Apache-2.0 |
| ASR + VAD + diarization + speaker ID | **sherpa-onnx AAR** (+ Silero VAD model) | Apache-2.0 / MIT |
| Telegram | **TDLib**, built from a pinned commit in your own CI | BSL-1.0 |
| Storage & crypto | **SQLCipher (sqlcipher-android) + Tink + Android Keystore**, one encrypted DB for everything | BSD-3 / Apache-2.0 |
| Vector search | Owned index (**hnswlib/USearch**) inside SQLCipher; ObjectBox only if it becomes a bottleneck | Apache-2.0 |
| Memory / timeline / agent | **Built in Kotlin** — no open-source Android implementation exists; borrow patterns from GraphRAG, mem0, Letta, Mycelia, Screenpipe | — |
| Reference apps to learn from | `google-ai-edge/gallery`, `SmolChat-Android` (Apache-2.0); read-only: `rikkahub`, `Signal-Android` (AGPL) | — |

**Do not adopt:** any memory framework (Python/server), any graph database (Kuzu archived, Cozo gone), Screenpipe (commercial licence), any full app (licence + scope mismatch), Serenity/Sentient (not found).

**Before Stage 2:** clear Q1–Q5 (product/legal), then run Spike-0 (four native toolchains in one build), Spike-6 (TDLib encryption semantics) and Spike-1 (runtime bake-off). The residual plan rests on evidence to be gathered, not on the assumption that "it sounds relevant".

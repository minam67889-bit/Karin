# Karin — Technical Documentation

Stage 2 architecture set. Read in this order.

| # | Document | What it answers |
|---|---|---|
| 1 | [`PRODUCT_SPEC.md`](PRODUCT_SPEC.md) | What the product is, for which device, with which budgets and success criteria |
| 2 | [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md) | Process model, storage topology, data flows, recovery, what runs in background |
| 3 | [`MODULE_BOUNDARIES.md`](MODULE_BOUNDARIES.md) | Gradle modules, ports/APIs, invariants, replaceability |
| 4 | [`DATA_MODEL.md`](DATA_MODEL.md) | Full schema (DDL), invariants, retention, migrations, size estimates |
| 5 | [`MEMORY_ENGINE.md`](MEMORY_ENGINE.md) | Taxonomy, extraction contract, confidence, consolidation, retrieval, quality gates |
| 6 | [`AI_RUNTIME.md`](AI_RUNTIME.md) | llama.cpp lifecycle, lease/preemption, model registry & verification, governor, grammars |
| 7 | [`TELEGRAM_INTEGRATION.md`](TELEGRAM_INTEGRATION.md) | Auth, session keys, backfill, incremental sync, mapping, failure matrix |
| 8 | [`AUDIO_PIPELINE.md`](AUDIO_PIPELINE.md) | Consent state machine, capture, VAD/ASR/diarization, retention, budgets |
| 9 | [`AGENT_SECURITY.md`](AGENT_SECURITY.md) | Tools, capabilities, validation, confirmation, injection defence, audit |
| 10 | [`THREAT_MODEL.md`](THREAT_MODEL.md) | Assets, adversaries, crypto spec, controls, residual risk, acceptance criteria |
| 11 | [`DEPENDENCIES.md`](DEPENDENCIES.md) | Every dependency with licence + verification state, rejections, size budget |
| 12 | [`BUILD_AND_RELEASE.md`](BUILD_AND_RELEASE.md) | Native builds, Gradle/manifest policy, CI gates, signing, reproducibility |
| 13 | [`TEST_STRATEGY.md`](TEST_STRATEGY.md) | Pyramid, fakes, corpora, migration/resilience/security tests, quality gates |
| 14 | [`LIFELOG_MODEL.md`](LIFELOG_MODEL.md) | How speech and messenger text become a bilingual, citable life-log |
| 15 | [`IMPLEMENTATION_ROADMAP.md`](IMPLEMENTATION_ROADMAP.md) | Spikes, phases, exit criteria, risk register |
| — | [`ARCHITECTURE_DECISIONS/`](ARCHITECTURE_DECISIONS/README.md) | 17 ADRs with alternatives and rejection reasons |

Root-level companions: [`../PROJECT_STATUS.md`](../PROJECT_STATUS.md), [`../DECISIONS.md`](../DECISIONS.md), [`../KNOWN_LIMITATIONS.md`](../KNOWN_LIMITATIONS.md), and the Stage 1 evidence in [`../research/`](../research/README.md).

## Conventions

- Tags: `[V]` verified against repo/API, `[D]` from project docs, `[A]` assumption, `[X]` unknown/unverified.
- "MUST/SHOULD/MAY" follow RFC 2119 intent.
- Budgets are `[target]` (engineering goal) or `[ceiling]` (release-blocking).
- IDs: requirements `FR-*`, decisions `D-*`, ADRs `ADR-*`, limitations `L-*`, spikes `S-*`.

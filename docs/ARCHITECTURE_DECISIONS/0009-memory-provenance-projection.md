# ADR-0009 — Memory as raw sources + provenance-bearing derived items

**Status:** Accepted · 2026-12-09

## Context
Stage 1 found every open-source memory framework (mem0, Letta, LlamaIndex, LangChain, GraphRAG) to be Python/TS server software with no Android runtime, and all of them assume a trustworthy, high-capability LLM. Our extractor is a 3–4B phone model that will be wrong. The product promise requires distinguishing observed fact from generated interpretation.

## Decision
- **L0 sources are immutable** (`message`, `transcript_segment`), captured verbatim, tagged untrusted.
- **L1 memory is derived**, never overwriting a source, with `trust_class` (`OBSERVED`/`USER_ASSERTED`/`INFERRED`), `confidence`, `extractor_model_id`, `prompt_version`, and **≥1 provenance row** citing a verbatim quote.
- Extraction output is grammar-constrained JSON; the **quote must be a substring of the cited source** (programmatic check), otherwise the item is dropped.
- Consolidation may supersede, never silently overwrite; conflicts become `NEEDS_REVIEW`; `user_confirmed` items are never auto-superseded.
- Summaries are always `INFERRED` and separately stored.
- L4 (FTS, vectors, timeline) are rebuildable projections.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| mem0/Letta-style "memory text + embedding" only | no evidence, no conflict handling, no way to answer "where did you learn that?" |
| GraphRAG-style community summaries as primary memory | built for large models and generous token budgets; summary-first loses the ability to cite a message |
| Single `notes` table with a `type` column | loses provenance cardinality (one fact from two sources) and auditability |
| Store only the LLM's summary, discard sources | destroys the product's only defence against hallucination |

## Consequences
- More schema and more pipeline stages; the payoff is verifiability and safe re-extraction with better models.
- Storage grows (provenance rows ~1.5× memory rows) — budgeted.
- Extraction precision becomes a measured gate (`TEST_STRATEGY.md` §7) rather than a vibe.
- UI must surface trust everywhere; a design cost accepted deliberately.

## Verification
`DATA_MODEL.md` §4 invariants as tests; `extract-gold` quality gate; citation-validity gate.

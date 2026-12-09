# ADR-0008 — FTS5 inside SQLCipher for keyword search

**Status:** Accepted, gated on S-02 · 2026-12-09

## Context
Semantic search alone is bad at names, ids, exact phrases and Farsi/Arabic orthographic variants — all common in personal data ("that message where he wrote the invoice number"). Hybrid retrieval needs a lexical arm that is fast, incremental and local.

## Decision
FTS5 virtual table inside the same SQLCipher DB, over a normalised `search_doc` projection (`unicode61 remove_diacritics 2`), with Persian/Arabic normalisation applied at write and query time (Yeh/Kaf mapping, digit normalisation, ZWNJ/tatweel removal, diacritic stripping). Original text is never modified.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| `LIKE`/regex scanning | not viable at 100k rows within the 200 ms budget |
| External search engine (Tantivy/Lucene port) | new native dependency, new index to keep encrypted |
| Embeddings only | misses exact strings, names, numbers; degrades badly for short queries |
| FTS4 | weaker ranking (`bm25` vs `matchinfo`), no `content=` external-content tables |

## Consequences
- Depends on FTS5 being compiled into the SQLCipher artefact (D-030). Fallback: `LIKE` with an explicit degraded banner — never a silent feature loss.
- Two tokenisers must agree at index and query time; a mismatch is a bug class that the golden query fixture catches.
- Ranking fusion (RRF) lives in Kotlin, not SQL, so it is unit-testable.

## Verification
Migration/schema test asserting FTS5 presence; `search-gold` fixture; p95 latency gate.

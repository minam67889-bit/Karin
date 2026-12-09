# ADR-0015 — No graph database; relationships as relational tables

**Status:** Accepted · 2026-12-09

## Context
The product models people, relationships, events and decisions — which invites a graph database. Stage 1 verified: Kuzu (the obvious embedded choice, vector+FTS included) is **archived** `[V]`; Cozo's repository is gone `[V]`; Neo4j is a server; DGraph/TerminusDB are servers; embedded RDF stores are either JVM-heavy or unmaintained on Android.

## Decision
Model the personal graph as ordinary tables (`person`, `person_identity`, `relationship`, `memory_provenance`, `timeline_entry`) in the existing SQLCipher DB, with recursive CTEs where traversal is genuinely needed.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| Kuzu | archived; no maintenance path |
| Cozo | repository unavailable |
| Neo4j/DGraph/ArangoDB | server processes; violates "no external server" |
| RDF triple store (Jena/RDF4J) | JVM weight, poor Android record, no encryption story |
| Graph structure inside JSON blobs | unqueryable, unindexed |

## Consequences
- Graph queries become SQL; for a personal graph (thousands of nodes, not millions) this is faster to build and easier to encrypt.
- Some traversals (e.g. "who introduced me to whom", 3-hop) are awkward; they are rare enough to write as CTEs.
- No second storage engine, no second key, no second backup concern.
- If the graph ever exceeds ~10⁵ edges with heavy traversal, revisit with a real measurement — not before.

## Verification
Person-page, timeline and provenance queries benchmarked in `search-gold`-style fixtures; recursive CTE tests for 2–3 hop questions.

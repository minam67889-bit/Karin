# ADR-0007 — Owned vector index (hnswlib) instead of an embedded vector DB

**Status:** Accepted, gated on S-02 · 2026-12-09

## Context
Stage 1 found **no** actively-maintained, Android-verified, permissively licensed embedded vector database with encryption:
- ObjectBox: Apache-2.0 **bindings**, but the repo contains only Java/Kotlin modules — **the native core is a prebuilt binary** `[V]`; un-auditable encryption.
- `sqlite-vec`: Apache-2.0, elegant, but no Android mention in the README `[V]` and no NDK build verified `[X]`.
- `sqlite-vss`: dead since 2024-05 `[V]`.
- Kuzu: **archived** `[V]`. Cozo: repository gone `[V]`.
- USearch: **its Java SDK binds through the FFM API and requires Java 25 — not available on ART** `[V]`. (Correction to the Stage 1 note that it had usable JNI bindings.)

## Decision
The **database is the source of truth for vectors** (`embedding` table). The search structure is an in-memory **hnswlib** index (header-only C++, Apache-2.0) behind a `VectorIndex` port, persisted as a graph file with opaque ids and rebuilt from the DB whenever stale. `sqlite-vec`, ObjectBox and a custom C++ index remain challengers if S-02 shows hnswlib cannot meet the latency/rebuild budget.

## Alternatives considered
| Alternative | Why rejected as default |
|---|---|
| ObjectBox | fastest to ship, but closed core + a second storage engine breaks "one encrypted DB, one key" and can't be audited |
| sqlite-vec | ideal shape (one file, SQL) — blocked on the NDK build; kept as challenger |
| FAISS | too heavy for Android, no JNI |
| Brute-force only | fine at 10k, unacceptable at 100k+ (p95 200 ms budget) |
| USearch Java SDK | unusable on Android (FFM/Java 25) `[V]` |

## Consequences
- We own ~1–2 kLOC of C++/JNI plus rebuild logic; in exchange the index is disposable and the encryption boundary stays single.
- Cold start must load/validate the index lazily (background), search degrades to keyword-only until ready.
- Memory: HNSW graph ~50 MB at 100k×384; vectors themselves stay in SQLite (mmap'd pages, not duplicated) — retrieve by id after ANN.
- Index quality (recall) is our responsibility: tests compare against brute force on fixtures.

## Verification
S-02: index 10k/100k/500k synthetic vectors — build time, query p95, memory, rebuild after process death, corruption recovery.

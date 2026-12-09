# Architecture Decisions

Numbered, immutable once accepted. A reversal is a **new** ADR that supersedes the old one (`Status: Superseded by ADR-XXXX`).

| ADR | Title | Status |
|---|---|---|
| [0001](0001-kotlin-compose-single-activity.md) | Kotlin + Compose, single-activity, no cross-platform shell | Accepted |
| [0002](0002-llm-runtime-llamacpp.md) | llama.cpp as the LLM runtime (with a LiteRT-LM bake-off gate) | Accepted, gated |
| [0003](0003-single-process-no-ipc.md) | Single process, no IPC services | Accepted |
| [0004](0004-speech-sherpa-onnx.md) | sherpa-onnx for ASR/VAD/diarization/speaker-ID | Accepted |
| [0005](0005-tdlib-self-built-aar.md) | TDLib built by us from a pinned commit | Accepted |
| [0006](0006-room3-sqlcipher-single-db.md) | Room 3 + SQLCipher, one encrypted database | Accepted, gated on S-02 |
| [0007](0007-vector-index-owned-hnsw.md) | Owned vector index (hnswlib) instead of an embedded vector DB | Accepted, gated on S-02 |
| [0008](0008-fts5-keyword-search.md) | FTS5 inside SQLCipher for keyword search | Accepted, gated on S-02 |
| [0009](0009-memory-provenance-projection.md) | Memory as raw sources + provenance-bearing derived items | Accepted |
| [0010](0010-agent-capability-model.md) | Agent = proposal + capability gate + confirmation; no remote skills | Accepted |
| [0011](0011-model-distribution-pinned-manifest.md) | Signed model manifest, user-initiated downloads, no auto-update | Accepted |
| [0012](0012-key-hierarchy-keystore.md) | Keystore KEK → DEK hierarchy; optional passphrase layer | Accepted |
| [0013](0013-local-only-network-isolation.md) | Local-only by construction; one network module, policy-guarded | Accepted |
| [0014](0014-background-jobs-journal.md) | Journaled, resumable jobs; FGS + WorkManager; no always-on capture | Accepted |
| [0015](0015-no-graph-database.md) | No graph database; relationships as relational tables | Accepted |
| [0016](0016-ulid-content-hash-ids.md) | ULID entity ids + SHA-256 content hashes | Accepted |
| [0017](0017-api31-target-harmonyos-stance.md) | API 31 floor, API 36 compile/target, explicit HarmonyOS-NEXT stance | Accepted |

**Format:** Context · Decision · Alternatives considered (and why rejected) · Consequences · Verification · Status.

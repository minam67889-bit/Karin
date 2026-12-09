# DATA_MODEL

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Engine:** SQLite via SQLCipher (`sqlcipher-android`), accessed through **Room 3**, FTS5 for keyword search, vectors stored as BLOBs in the same encrypted database.
**Principle:** *one encrypted database is the source of truth; every index is a rebuildable projection* (ADR-0006/0007/0008).

---

## 1. Design rules

| # | Rule | Rationale |
|---|---|---|
| D1 | **Raw sources and derived memory are separate tables.** A `message`/`transcript_segment` is never rewritten by an extractor. | Provenance must survive re-extraction with a better model |
| D2 | **Every derived row carries `trust_class` + provenance rows.** `OBSERVED` (quoted from a source), `USER_ASSERTED` (typed by the user), `INFERRED` (model-generated). | The product's core promise: generated ≠ verified |
| D3 | **Provenance is a table, not a column.** A memory can cite several sources; a source can support many memories. | Consolidation across chat + transcript |
| D4 | **Deletes are tombstoned, then physically purged.** `deleted_at` set immediately; purge job removes rows, FTS entries, vectors, blobs. | Recoverable UI deletes + hard "forget" |
| D5 | **External ids never become our primary keys.** `tg_chat_id`, `tg_message_id` live in unique constraints on our ULIDs. | Transport independence |
| D6 | **Text columns are plaintext *inside* the encrypted DB.** No field-level encryption for text (page encryption covers it); only blobs get Tink AEAD. | Avoids double encryption and unsearchable fields |
| D7 | **Timestamps: `observed_at` (reality) and `device_at` (clock) stored separately.** | Phone clocks drift; Telegram/voice clocks disagree |
| D8 | **No nullable column means two things.** Optionality is explicit (`*_at` null = never; `status` enum covers states). | Prevents `NULL` overloading bugs |
| D9 | **All tables have `id TEXT` ULID** (26 chars, lexicographically sortable) except pure join/search tables where an INTEGER rowid is required by FTS5. | Stable, sortable, no coordination |

**FTS5 availability note:** SQLCipher must be built with FTS5 enabled. `sqlcipher-android` ships prebuilt, so **FTS5 presence must be verified at runtime on first launch** and is a blocking item of spike **S-02**. If absent, the fallback is a plain `LIKE`-based index (degraded, documented) — the schema below is designed so only `search_fts` is affected.

---

## 2. Entity-relationship overview

```mermaid
erDiagram
  PERSON ||--o{ PERSON_IDENTITY : has
  PERSON ||--o{ RELATIONSHIP : from
  PERSON ||--o{ VOICEPRINT : enrols
  CHAT ||--o{ MESSAGE : contains
  PERSON ||--o{ MESSAGE : authors
  CONVERSATION ||--o{ AUDIO_SESSION : records
  AUDIO_SESSION ||--o{ TRANSCRIPT_SEGMENT : yields
  PERSON ||--o{ TRANSCRIPT_SEGMENT : speaks
  MEMORY_ITEM ||--o{ MEMORY_PROVENANCE : cites
  MESSAGE ||--o{ MEMORY_PROVENANCE : supports
  TRANSCRIPT_SEGMENT ||--o{ MEMORY_PROVENANCE : supports
  MEMORY_ITEM ||--o| COMMITMENT : details
  MEMORY_ITEM ||--o{ TIMELINE_ENTRY : places
  MEMORY_ITEM ||--o{ EMBEDDING : indexed_by
  MESSAGE ||--o{ EMBEDDING : indexed_by
  TOOL_AUDIT }o--|| CAPABILITY_GRANT : under
```

---

## 3. Schema (DDL)

> Room 3 entities mirror this DDL 1:1; the SQL is normative so migrations can be reviewed independently of Kotlin.

### 3.1 Meta and settings

```sql
CREATE TABLE schema_meta (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  version INTEGER NOT NULL,             -- Room schema version
  app_version TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  db_uuid TEXT NOT NULL                 -- identifies this install's data set
);

CREATE TABLE settings (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE model_registry (
  id TEXT PRIMARY KEY,                  -- ULID
  sha256 TEXT NOT NULL UNIQUE,
  filename TEXT NOT NULL,
  display_name TEXT NOT NULL,
  params_b REAL,                        -- e.g. 3.8
  quant TEXT,                           -- e.g. Q4_K_M
  ctx_max INTEGER,
  size_bytes INTEGER NOT NULL,
  license_id TEXT NOT NULL,             -- SPDX-ish id from the manifest
  license_accepted_at INTEGER,
  source_url TEXT NOT NULL,
  state TEXT NOT NULL CHECK (state IN ('REFERENCED','DOWNLOADING','READY','CORRUPT','MISSING')),
  role TEXT NOT NULL CHECK (role IN ('CHAT','EMBED','ASR','DIARIZE','VAD','SPEAKER')),
  added_at INTEGER NOT NULL
);

CREATE TABLE consent_record (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL CHECK (kind IN ('MIC_RECORDING','VOICEPRINT','TELEGRAM_SYNC','MODEL_DOWNLOAD','EXPORT')),
  scope_json TEXT NOT NULL,             -- e.g. {"chatIds":[...],"until":...}
  method TEXT NOT NULL,                 -- UI surface + version, for audit
  granted_at INTEGER NOT NULL,
  revoked_at INTEGER
);
```

### 3.2 People

```sql
CREATE TABLE person (
  id TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  is_self INTEGER NOT NULL DEFAULT 0,
  notes TEXT,
  merged_into TEXT REFERENCES person(id),   -- soft merge, see person_merge
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted_at INTEGER
);

CREATE TABLE person_identity (             -- provider ids: never primary keys
  person_id TEXT NOT NULL REFERENCES person(id) ON DELETE CASCADE,
  provider TEXT NOT NULL CHECK (provider IN ('TELEGRAM','MANUAL','IMPORT')),
  provider_user_id TEXT NOT NULL,
  PRIMARY KEY (provider, provider_user_id)
);

CREATE TABLE person_alias (
  id TEXT PRIMARY KEY,
  person_id TEXT NOT NULL REFERENCES person(id) ON DELETE CASCADE,
  alias_type TEXT NOT NULL CHECK (alias_type IN ('USERNAME','DISPLAY','PHONE','NICKNAME')),
  value_raw TEXT NOT NULL,
  value_norm TEXT NOT NULL,              -- lowercase, unicode-normalised, for matching
  source_ref TEXT,
  UNIQUE (person_id, alias_type, value_norm)
);

CREATE TABLE relationship (
  id TEXT PRIMARY KEY,
  from_person TEXT NOT NULL REFERENCES person(id),
  to_person TEXT NOT NULL REFERENCES person(id),
  type TEXT NOT NULL,                    -- FAMILY | FRIEND | COLLEAGUE | CLIENT | OTHER
  strength REAL,                         -- 0..1 derived salience
  since_at INTEGER,
  until_at INTEGER,
  trust_class TEXT NOT NULL CHECK (trust_class IN ('OBSERVED','USER_ASSERTED','INFERRED')),
  created_at INTEGER NOT NULL,
  deleted_at INTEGER,
  CHECK (from_person <> to_person)
);
```

### 3.3 Telegram sources

```sql
CREATE TABLE chat (
  id TEXT PRIMARY KEY,
  tg_chat_id INTEGER NOT NULL UNIQUE,
  type TEXT NOT NULL CHECK (type IN ('PRIVATE','GROUP','SUPERGROUP','CHANNEL','SAVED')),
  title TEXT,
  ai_enabled INTEGER NOT NULL DEFAULT 1,      -- per-chat "include in memory"
  history_available INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  deleted_at INTEGER
);

CREATE TABLE message (
  id TEXT PRIMARY KEY,
  chat_id TEXT NOT NULL REFERENCES chat(id) ON DELETE CASCADE,
  tg_message_id INTEGER NOT NULL,
  sender_person_id TEXT REFERENCES person(id),
  sent_at INTEGER NOT NULL,
  edited_at INTEGER,
  device_at INTEGER NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('TEXT','CAPTION','SERVICE','DOC','OTHER')),
  text TEXT,                                   -- UNTRUSTED content, stored verbatim
  content_hash TEXT NOT NULL,                  -- sha256(chat_id|msg_id|text|edited_at)
  reply_to_message_id TEXT,
  forwarded_from TEXT,
  deleted_at INTEGER,
  UNIQUE (chat_id, tg_message_id)
);

CREATE TABLE sync_state (
  chat_id TEXT PRIMARY KEY REFERENCES chat(id) ON DELETE CASCADE,
  oldest_loaded_msg_id INTEGER,
  newest_loaded_msg_id INTEGER,
  fully_backfilled INTEGER NOT NULL DEFAULT 0,
  last_run_at INTEGER,
  last_error_code TEXT,
  next_retry_at INTEGER
);
```

### 3.4 Audio sources

```sql
CREATE TABLE conversation (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL CHECK (kind IN ('RECORDED','TELEGRAM_CHAT','MANUAL')),
  title TEXT,
  started_at INTEGER,
  ended_at INTEGER,
  created_at INTEGER NOT NULL
);

CREATE TABLE audio_session (
  id TEXT PRIMARY KEY,
  conversation_id TEXT REFERENCES conversation(id),
  started_at INTEGER NOT NULL,
  ended_at INTEGER,
  duration_ms INTEGER,
  consent_id TEXT NOT NULL REFERENCES consent_record(id),
  audio_blob_id TEXT,                          -- null after retention purge
  status TEXT NOT NULL CHECK (status IN ('RECORDING','RECORDED','TRANSCRIBED','FAILED','PURGED')),
  retention TEXT NOT NULL CHECK (retention IN ('DELETE_AFTER_PROCESSING','KEEP')),
  processed_at INTEGER,
  deleted_at INTEGER
);

CREATE TABLE transcript_segment (
  id TEXT PRIMARY KEY,
  audio_session_id TEXT NOT NULL REFERENCES audio_session(id) ON DELETE CASCADE,
  idx INTEGER NOT NULL,
  start_ms INTEGER NOT NULL,
  end_ms INTEGER NOT NULL,
  text TEXT NOT NULL,                          -- UNTRUSTED content
  lang TEXT,
  lang_confidence REAL,
  asr_model_id TEXT,
  avg_logprob REAL,                            -- ASR per-segment confidence, if provided
  speaker_anon INTEGER,                        -- 0..n from diarization (never an identity)
  speaker_person_id TEXT REFERENCES person(id),-- set only via enrolment match + user confirm
  speaker_confidence REAL,
  content_hash TEXT NOT NULL,
  UNIQUE (audio_session_id, idx)
);

CREATE TABLE voiceprint (                      -- BIOMETRIC: separate consent required
  id TEXT PRIMARY KEY,
  person_id TEXT REFERENCES person(id),
  embedding_blob_id TEXT NOT NULL,             -- Tink-encrypted
  model_id TEXT NOT NULL,
  dim INTEGER NOT NULL,
  consent_id TEXT NOT NULL REFERENCES consent_record(id),
  created_at INTEGER NOT NULL,
  revoked_at INTEGER
);
```

### 3.5 Derived memory

```sql
CREATE TABLE memory_item (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL CHECK (kind IN
    ('FACT','PREFERENCE','EVENT','DECISION','PROMISE','RELATIONSHIP_NOTE','PERSON_NOTE','TOPIC')),
  status TEXT NOT NULL DEFAULT 'ACTIVE'
    CHECK (status IN ('ACTIVE','SUPERSEDED','REJECTED','DELETED','NEEDS_REVIEW')),
  claim TEXT NOT NULL,                          -- one sentence, user-readable
  payload_json TEXT,                           -- typed fields (see MEMORY_ENGINE §4)
  subject_person_id TEXT REFERENCES person(id),
  occurred_at INTEGER,                          -- when it happened (may be null/approximate)
  occurred_precision TEXT CHECK (occurred_precision IN ('EXACT','DAY','WEEK','MONTH','UNKNOWN')),
  valid_from INTEGER, valid_to INTEGER,
  trust_class TEXT NOT NULL CHECK (trust_class IN ('OBSERVED','USER_ASSERTED','INFERRED')),
  confidence REAL NOT NULL CHECK (confidence BETWEEN 0 AND 1),
  extractor_model_id TEXT,                     -- null for USER_ASSERTED
  extractor_version TEXT NOT NULL,             -- prompt+schema version, e.g. "extract-v3"
  user_confirmed INTEGER NOT NULL DEFAULT 0,
  superseded_by TEXT REFERENCES memory_item(id),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted_at INTEGER
);

CREATE TABLE memory_provenance (
  id TEXT PRIMARY KEY,
  memory_id TEXT NOT NULL REFERENCES memory_item(id) ON DELETE CASCADE,
  source_kind TEXT NOT NULL CHECK (source_kind IN ('MESSAGE','TRANSCRIPT_SEGMENT','MANUAL_NOTE','MEMORY_ITEM')),
  source_id TEXT NOT NULL,                      -- id in the table named by source_kind
  quote TEXT,                                   -- verbatim span that supports the claim
  span_start INTEGER, span_end INTEGER,         -- char offsets within source text
  weight REAL NOT NULL DEFAULT 1.0,             -- provenance strength for ranking
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_prov_source ON memory_provenance(source_kind, source_id);
CREATE INDEX idx_prov_memory ON memory_provenance(memory_id);

CREATE TABLE commitment (                       -- DECISION/PROMISE detail (1:1 with memory_item)
  memory_id TEXT PRIMARY KEY REFERENCES memory_item(id) ON DELETE CASCADE,
  direction TEXT NOT NULL CHECK (direction IN ('I_PROMISED','THEY_PROMISED','MUTUAL')),
  counterparty_person_id TEXT REFERENCES person(id),
  due_at INTEGER,
  due_precision TEXT CHECK (due_precision IN ('EXACT','DAY','WEEK','MONTH','UNKNOWN')),
  status TEXT NOT NULL CHECK (status IN ('OPEN','DONE','BROKEN','CANCELLED')),
  closed_at INTEGER,
  closed_by TEXT CHECK (closed_by IN ('USER','INFERRED'))
);

CREATE TABLE timeline_entry (
  id TEXT PRIMARY KEY,
  at INTEGER NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('MESSAGE','TRANSCRIPT','EVENT','DECISION','PROMISE','SUMMARY','NOTE')),
  ref_id TEXT NOT NULL,                          -- id of the referenced row
  person_ids_json TEXT,                          -- denormalised for fast person timelines
  title TEXT NOT NULL,
  salience REAL NOT NULL DEFAULT 0.5,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_timeline_at ON timeline_entry(at DESC);
CREATE INDEX idx_timeline_kind_at ON timeline_entry(kind, at DESC);

CREATE TABLE summary (
  id TEXT PRIMARY KEY,
  scope_kind TEXT NOT NULL CHECK (scope_kind IN ('CONVERSATION','DAY','WEEK','PERSON','TOPIC')),
  scope_id TEXT,
  period_start INTEGER, period_end INTEGER,
  text TEXT NOT NULL,                            -- always INFERRED
  model_id TEXT NOT NULL,
  prompt_version TEXT NOT NULL,
  supersedes TEXT REFERENCES summary(id),
  created_at INTEGER NOT NULL,
  deleted_at INTEGER
);
```

### 3.6 Search projections

```sql
-- Unified searchable text. FTS5 needs an INTEGER rowid, so this table uses one.
CREATE TABLE search_doc (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_kind TEXT NOT NULL CHECK (owner_kind IN ('MESSAGE','TRANSCRIPT_SEGMENT','MEMORY_ITEM','SUMMARY','PERSON_NOTE')),
  owner_id TEXT NOT NULL,
  text TEXT NOT NULL,
  lang TEXT,
  updated_at INTEGER NOT NULL,
  UNIQUE (owner_kind, owner_id)
);

CREATE VIRTUAL TABLE search_fts USING fts5(
  text, lang,
  content='search_doc', content_rowid='id',
  tokenize="unicode61 remove_diacritics 2"
);

CREATE TABLE embedding (
  owner_kind TEXT NOT NULL CHECK (owner_kind IN ('MESSAGE','TRANSCRIPT_SEGMENT','MEMORY_ITEM','SUMMARY')),
  owner_id TEXT NOT NULL,
  model_id TEXT NOT NULL,
  dim INTEGER NOT NULL,
  vector BLOB NOT NULL,               -- float32 little-endian, L2-normalised
  created_at INTEGER NOT NULL,
  PRIMARY KEY (owner_kind, owner_id, model_id)
);

CREATE TABLE index_meta (
  name TEXT PRIMARY KEY,              -- 'hnsw'
  model_id TEXT NOT NULL,
  dim INTEGER NOT NULL,
  item_count INTEGER NOT NULL,
  built_at INTEGER,
  is_stale INTEGER NOT NULL DEFAULT 1
);
```

**Farsi/Arabic normalisation:** before insert into `search_doc.text`, `FarsiNormalizer` maps Arabic Yeh/Kaf to Persian forms, strips ZWNJ/tatweel, normalises digits, and removes diacritics. The *original* text is never altered — only the search projection. Query strings pass through the same normaliser.

### 3.7 Jobs, agent, diagnostics

```sql
CREATE TABLE job (
  id TEXT PRIMARY KEY,
  stage TEXT NOT NULL CHECK (stage IN
    ('INGEST','EXTRACT','EMBED','INDEX','SUMMARIZE','TRANSCRIBE','DIARIZE','PURGE','REINDEX','EXPORT')),
  target_kind TEXT NOT NULL,
  target_id TEXT,
  version TEXT NOT NULL,              -- stage logic version; bump => re-run allowed
  priority INTEGER NOT NULL DEFAULT 100,
  state TEXT NOT NULL CHECK (state IN ('QUEUED','RUNNING','DONE','FAILED','INTERRUPTED','CANCELLED')),
  attempts INTEGER NOT NULL DEFAULT 0,
  last_error_code TEXT,
  retry_at INTEGER,
  lease_until INTEGER,
  created_at INTEGER NOT NULL,
  started_at INTEGER,
  finished_at INTEGER,
  UNIQUE (stage, target_kind, target_id, version)
);
CREATE INDEX idx_job_run ON job(state, priority, retry_at);

CREATE TABLE capability_grant (
  id TEXT PRIMARY KEY,
  tool_name TEXT NOT NULL,
  scope_json TEXT NOT NULL,           -- {"chatIds":[...],"personIds":[...],"maxItems":10}
  granted_at INTEGER NOT NULL,
  expires_at INTEGER,
  revoked_at INTEGER,
  granted_via TEXT NOT NULL           -- UI surface id, for audit
);

CREATE TABLE tool_audit (
  id TEXT PRIMARY KEY,
  at INTEGER NOT NULL,
  tool_name TEXT NOT NULL,
  risk TEXT NOT NULL CHECK (risk IN ('READ_ONLY','MUTATING','EGRESS','DESTRUCTIVE')),
  args_digest TEXT NOT NULL,           -- sha256 of canonical JSON: never the raw args
  args_redacted TEXT,                  -- safe preview (ids, counts) for the audit viewer
  capability_id TEXT REFERENCES capability_grant(id),
  decision TEXT NOT NULL CHECK (decision IN ('ALLOW','DENY','CONFIRM_GRANTED','CONFIRM_DENIED')),
  deny_reason TEXT,
  conversation_id TEXT,                -- which chat turn produced it
  result_summary TEXT,
  error_code TEXT
);
CREATE INDEX idx_audit_at ON tool_audit(at DESC);

CREATE TABLE diagnostic_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at INTEGER NOT NULL,
  level TEXT NOT NULL,
  code TEXT NOT NULL,                  -- stable code, e.g. "ASR_MODEL_LOAD_FAILED"
  detail TEXT,                         -- redacted: no message text, no PII
  bytes_used INTEGER
);
```

---

## 4. Invariants and enforced constraints

1. **INV-1** `memory_item.trust_class = 'INFERRED'` ⇒ `extractor_model_id IS NOT NULL`. (CHECK cannot reference other tables; enforce with a trigger.)
2. **INV-2** Every `memory_item` row has ≥ 1 `memory_provenance` row, **except** `USER_ASSERTED` manual notes (which may have `MANUAL_NOTE` provenance pointing at themselves).
3. **INV-3** `transcript_segment.speaker_person_id` may only be set when `speaker_confidence ≥ 0.8` **and** the target person has a non-revoked `voiceprint`. Enforced in `:memory`, asserted in tests.
4. **INV-4** `audio_session.audio_blob_id` becomes `NULL` when `retention='DELETE_AFTER_PROCESSING'` and `status='TRANSCRIBED'`.
5. **INV-5** Deleting a `message`/`transcript_segment` cascades to `memory_provenance`; a memory left with zero provenance becomes `status='NEEDS_REVIEW'`, never silently kept as fact.
6. **INV-6** `search_doc` and `embedding` have exactly one row per `(owner_kind, owner_id)` per model — upsert semantics.
7. **INV-7** No table stores an API key, password, TDLib auth key, or raw DB key. (Test: schema scan + fixture scan.)

---

## 5. Key queries (performance-critical paths)

**5.1 Hybrid search (keyword arm)**
```sql
SELECT sd.owner_kind, sd.owner_id, bm25(search_fts) AS score
FROM search_fts JOIN search_doc sd ON sd.id = search_fts.rowid
WHERE search_fts MATCH ?             -- normalised, prefix-expanded
ORDER BY score LIMIT 50;
```

**5.2 Semantic arm** — outside SQL: `VectorIndex.search(q, k=50, filter)` → ids → hydrate from `embedding`/owner tables.

**5.3 Fusion (RRF, k=60)** — in `:core-data-search`, pure Kotlin, unit-tested:
`score(d) = Σ_arm 1/(60 + rank_arm(d))`, then filter (`person`, `date range`, `kind`), then cap to context budget.

**5.4 Person page**
```sql
SELECT m.id, m.claim, m.kind, m.occurred_at, m.confidence,
       (SELECT count(*) FROM memory_provenance p WHERE p.memory_id = m.id) AS sources
FROM memory_item m
WHERE m.subject_person_id = ? AND m.status = 'ACTIVE' AND m.deleted_at IS NULL
ORDER BY m.occurred_at DESC LIMIT 100;
```

**5.5 Timeline window (multi-resolution)**
```sql
SELECT * FROM timeline_entry
WHERE at BETWEEN ? AND ?
ORDER BY at DESC
LIMIT ?;   -- coarse buckets computed in Kotlin (per-day counts) for zoom levels
```

**5.6 Open promises**
```sql
SELECT m.claim, c.due_at, c.direction, c.counterparty_person_id
FROM commitment c JOIN memory_item m ON m.id = c.memory_id
WHERE c.status = 'OPEN' AND m.deleted_at IS NULL
ORDER BY c.due_at IS NULL, c.due_at ASC;
```

**5.7 Context assembly** — three queries (top memory, top messages, top transcript segments) + provenance hydration; all bounded (`LIMIT`), all parameterised.

---

## 6. Retention, purge and GC

| Data | Default retention | Mechanism |
|---|---|---|
| Raw audio | **Purged after successful transcription** (opt-in keep) | `PURGE` job → blob delete + `audio_blob_id = NULL` |
| Transcripts | Kept until user deletes the session | Tombstone → purge job |
| Messages | Kept (user-controlled per chat) | Tombstone → purge job |
| Derived memory | Kept while provenance exists | Cascade on source delete |
| `diagnostic_log` | 7 days / 2 MB ring | Trim on open |
| `tool_audit` | Permanent (user-exportable) | Immutable by design |
| `job` rows | 30 days after `DONE` | Trim job |
| Embeddings | Follow owner row | Delete in same transaction, index rebuild scheduled |
| Voiceprints | Until revoked | Revocation sets `revoked_at`, blob purged |

**Purge must be verifiable.** After a purge, the test suite greps the raw DB file bytes and blob files for a sentinel string that existed only in the purged row. SQLite free pages can retain remnants — therefore purge runs `PRAGMA secure_delete=ON` (verify SQLCipher honours it) and, for "forget everything", recreates the DB from scratch with a new key.

---

## 7. Migrations

- Room `Migration` objects, one per version, **never** destructive fallbacks in release builds (`fallbackToDestructiveMigration` is forbidden; a compile-time check fails the build if present).
- Every migration test runs on a **real SQLCipher** database with a fixture from the previous version (see `TEST_STRATEGY.md` §5).
- Migrations are **forward-only**; downgrade = export + reimport.
- Vector/FTS tables are exempt from careful migration: on schema change they are dropped and rebuilt from source (this is why they must stay pure projections).
- A migration that could exceed 2 s blocks the splash with a progress surface and holds a `job` row so a kill mid-migration is recoverable (transactional DDL inside one transaction).

---

## 8. Size estimates at target scale (100k messages, 500 h audio)

| Table/artifact | Estimate | Basis |
|---|---|---|
| `message` (text avg 120 chars) | ~35 MB + indices ~15 MB | 100k rows |
| `transcript_segment` (500 h, ~12 s segments) | ~150k rows, ~45 MB | 1.5k segments/hour |
| `memory_item` + provenance | ~40k items, ~60 MB | 0.4 items/message |
| `embedding` (384-d float32) | 240k × 1.5 KB ≈ **360 MB** | dominant cost |
| `search_fts` | ~60 MB | FTS5 ~1.5× text |
| `timeline_entry` | ~120k rows, ~25 MB | |
| HNSW graph structure | ~50 MB | ~200 B/node at M=16 |
| **Total DB** | **≈ 0.8–1.1 GB** | within the 2.5 GB budget |
| Audio (if kept) | ~60 MB/h ≈ **30 GB** | why default is delete |

**Consequence:** vector storage is the largest single growth term; a 768-d embedder doubles it. This is a stated reason to prefer 384-d unless quality demands otherwise (spike S-05).

---

## 9. Backups, export, import

- **Android backup**: `android:allowBackup="false"`; explicit `data_extraction_rules` excluding the DB, TDLib dir and blobs (belt and braces).
- **Export format** `.karin` (see `DEPENDENCIES.md` §7): header JSON (schema version, app version, key derivation params, model ids), then a Tink-AEAD encrypted stream of NDJSON per table. Passphrase-derived key (Argon2id) — **not** the device key, so the archive is portable.
- **Import**: new ULIDs are *not* regenerated (ids preserved for provenance integrity); conflicts resolved by `content_hash`; importing into a non-empty DB is allowed and merged with a report.
- **No implicit sync.** There is no mechanism to move data between devices other than export/import by explicit user action (ADR-0013).

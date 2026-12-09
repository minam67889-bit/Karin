# ADR-0016 — ULID entity ids + SHA-256 content hashes

**Status:** Accepted · 2026-12-09

## Context
Sync is resumable and replayable, imports merge into existing data, and provenance references rows across tables. Ids must be stable, sortable for pagination, generatable offline, and not guessable as "the nth thing the user ever did" (a minor but real privacy leak in sequential ints).

## Decision
- Entity ids: **ULID** (26 chars, 48-bit ms timestamp + 80-bit randomness), stored as TEXT.
- Dedupe/integrity: **SHA-256 content hash** over a canonical field tuple per source type (e.g. `chat_id|message_id|text|edited_at`).
- External ids (Telegram, etc.) live only in unique constraints, never as primary keys.
- FTS5 tables use INTEGER rowids (required by FTS5) mapped to ULIDs via `search_doc`.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| AUTOINCREMENT integers | reveals volume/order, breaks merging across exports, awkward for provenance across tables |
| UUIDv4 | not sortable; poorer index locality |
| UUIDv7 | equivalent in spirit; ULID chosen for the compact 26-char text form |
| Composite natural keys | brittle across edits (an edited message changes its "identity") |

## Consequences
- 26-byte text keys cost a little more than integers in indices; acceptable at our scale (<1 M rows).
- `content_hash` enables idempotent re-ingest and cheap change detection (`edited_at` + hash).
- Import preserves ids, so provenance survives export/import.

## Verification
Unit tests for monotonic ordering, collision handling, and dedupe on replay; import/export round-trip preserving ids.

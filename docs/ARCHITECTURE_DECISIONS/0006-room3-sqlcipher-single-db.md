# ADR-0006 — Room 3 + SQLCipher, one encrypted database

**Status:** Accepted, gated on spike S-02 · 2026-12-09

## Context
Fixed decision: Room with SQLCipher. Verification found two things Stage 1 did not: AndroidX now ships **`room3`** (the old `room` module is absent from the `androidx/androidx` tree) and `sqlcipher-android` exposes `net.zetetic.database.sqlcipher.SupportOpenHelperFactory`, i.e. the classic `SupportSQLiteOpenHelper.Factory` integration point. Room 3's driver model and SQLCipher's factory compatibility have **not** been exercised together.

## Decision
One SQLCipher database is the single source of truth for messages, memory, people, timeline, jobs, audit, FTS and vectors. Accessed through Room 3 with `SupportOpenHelperFactory`. Page encryption (AES-256) with a raw 256-bit key derived outside SQLCipher. No second database. TDLib's database is the only unavoidable other store and is keyed independently.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| SQLDelight | excellent, but Room is the fixed decision; SQLDelight remains the fallback if Room 3 + SQLCipher fails S-02 |
| Two databases (content vs index) | two keys, two failure modes, cross-DB consistency problems |
| Field-level encryption in a plain SQLite DB | unsearchable fields, key sprawl, worse than page-level |
| Plain SQLite + app-level crypto | guarantees nothing against file extraction of a WAL/journal |
| `androidx.security:security-crypto` | deprecated upstream `[D]` |

## Consequences
- FTS5 must exist in the SQLCipher build; if not, search degrades to `LIKE` and the fallback is visible (D-030).
- WAL/journal encryption behaviour must be verified (S-02) or set to `journal_mode=DELETE`.
- Vector BLOBs live in the same file, so DB size grows ~360 MB at 100k items — budgeted in `DATA_MODEL.md` §8.
- Migrations become single-transaction, tested against real encrypted fixtures.
- `secure_delete` + recreate-on-wipe is the strategy for free-page remnants.

## Verification
S-02: Room 3 + SQLCipher open/migrate/rekey; FTS5 availability; WAL behaviour; 100k-row query latency on API 31 device.

# ADR-0014 — Journaled, resumable jobs; FGS + WorkManager; no always-on capture

**Status:** Accepted · 2026-12-09

## Context
Android 12 (API 31) restricts starting foreground services from the background; Huawei's power management is aggressive and user-configurable; TDLib backfill can run for hours; a 4B model cannot be reloaded per item. The product must survive process death without losing work or duplicating it.

## Decision
- Every long operation is a row in `job` with a state machine (`QUEUED/RUNNING/DONE/FAILED/INTERRUPTED/CANCELLED`), attempts, `retry_at`, `lease_until`, and a **version** so logic changes can re-run.
- Stage implementations are **idempotent** for `(stage, target, version)`.
- Execution hosts: foreground services (`microphone` for recording, `dataSync` for sync) and `WorkManager` (charging/idle constraints) for ASR, extraction, embedding, summarisation, purge.
- On process start, `RUNNING` rows older than the process start are marked `INTERRUPTED` and rescheduled.
- **No always-on listening, no scheduled silent recording, no real-time push.** These are documented product limitations, not backlog items.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| `Service` without journal | data loss on every OEM kill; duplicate work on retry |
| WorkManager for everything | can't hold a mic session or a live TDLib connection; subject to 10-minute windows |
| AlarmManager-driven recording | would require background FGS starts (blocked) and is legally indefensible |
| Keeping the LLM resident to "save reload time" | violates the RAM budget and battery expectations |

## Consequences
- Slight latency between "message arrives" and "memory extracted" — acceptable and visible in the UI ("indexing 1,204 items").
- Pipeline observability is nearly free (the journal *is* the UI's data source).
- Users must run the reliability setup flow (autostart/battery exemption) for background sync; the app explains it instead of silently failing.

## Verification
`TEST_STRATEGY.md` §6 chaos tests (kill at every stage boundary).

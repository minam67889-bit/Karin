# LIFELOG_MODEL

**Status:** Stage 3 working design · **Date:** 2026-12-09
**Scope:** how Karin turns a day of mixed Persian/English speech and messenger text into a memory that is
searchable, citable and forgettable.
**Related:** `AUDIO_PIPELINE.md`, `MEMORY_ENGINE.md`, `TELEGRAM_INTEGRATION.md`, `DATA_MODEL.md`, `../DECISIONS.md` D-062…D-065, `../research/STAGE3_SIMILAR_APPS.md`.

---

## 1. What "Mycelia on a phone" changes

Mycelia (MIT, studied in `../research/STAGE3_SIMILAR_APPS.md`) is a desktop life-log: it records, cuts the
recording at meaningful boundaries, transcribes each cut, and keeps several **time resolutions** of the same
day so the owner can zoom from a minute to a month without re-reading everything. Karin keeps that spine and
loses the desktop:

| Mycelia idea | Karin form | Why it survives the move |
|---|---|---|
| Boundary reasons instead of fixed-length chunks | Every segment stores **why** it ended (`SILENCE`, `MAX_LEN`, `TOPIC_SHIFT`, `INTERRUPTION`, `MANUAL_STOP`) | On a phone the reason is also what tells the pipeline whether to re-transcribe a cut |
| Multi-resolution timeline | 4 levels: raw item → session → day → person/project | 12 GB of RAM and a small model cannot answer "summarise the week" from raw audio |
| Retry state machine per stage | Each capture moves through explicit states; a failed stage is retried, never skipped | Battery death mid-transcription is the normal case, not the exception |
| Local-first storage | Everything encrypted at rest on the phone; no sync service | Non-negotiable (ADR-0013) |

What is **not** borrowed: continuous 24/7 raw recording. `AUDIO_PIPELINE.md` §2 forbids it (consent gate,
visible indicator, no scheduled silent recording), and a phone that records everything all day is a battery
and legal problem, not a feature.

## 2. The pipeline

```mermaid
flowchart LR
  A[consent valid] --> B[mic / FGS]
  B --> C[VAD frames 30 ms]
  C -->|SpeechEnd + reason| D[segment PCM]
  D --> E[ASR per segment, language hint]
  E --> F[transcript verbatim + lang per segment]
  F --> G[PCM deleted by default]
  F --> H[extraction -> memory items]
  H --> I[provenance + confidence gates]
  I --> J[timeline levels]
  F --> K[FTS + vector index]
  J --> K
```

Every arrow is a row with state, so a killed process resumes where it stopped instead of re-doing the day.

## 3. Bilingual policy (the part that decides whether this is usable)

The owner speaks Persian, English and both at once, and the messenger text does the same. Three rules:

1. **Language is per segment, never per document.** A recording of one conversation can carry `fa`, `en`
   and `null` (mixed) segments; `TranscriptSegment.language` already exists for that
   (`engine-speech/…/SpeechPorts.kt`).
2. **Mixed segments are tagged `null`, not guessed.** `Bilingual.languageHint` returns `fa`/`en` only when
   one script holds ≥80 % of the letters; otherwise the segment is mixed and no single tag is written.
   A wrong tag is worse than no tag: it makes a Persian sentence unreachable from an English query.
3. **One fold for retrieval, originals untouched.** Documents and queries both go through
   `FarsiNormalizer` + `Bilingual.searchTokens` (Persian letter folding, Arabic-Indic digits, ZWNJ, Latin
   case folding, punctuation). Stored text is never modified — `DATA_MODEL.md` §3.6.

**Answer language.** The assistant mirrors the user's last turn, including a deliberate mix, and is told not
to translate into a third language (`ChatEngine.systemPrompt`).

## 4. Timeline levels

| Level | Unit | Built from | Regenerable |
|---|---|---|---|
| L0 raw item | one message, one transcript segment, one manual note | source verbatim | no — it is the evidence |
| L1 session | contiguous speech or one chat day | L0 + boundary reasons | yes |
| L2 day | 24 h summary | L1 | yes, marked `INFERRED` |
| L3 entity | person / project across days | memory items + L2 | yes, marked `INFERRED` |

Only L0 is `OBSERVED`. Everything above it is `INFERRED` and must render differently in the UI
(`PRODUCT_SPEC.md` FR-M-4). Deleting an L3 entity must cascade to the memory items that built it, never to L0.

## 5. Sources, in the order they will be wired

| Source | Status | Mechanism | Trust |
|---|---|---|---|
| Manual notes / cards | **implemented** (`app/memory/CardStore.kt`) | user types it | `OBSERVED`, highest |
| Mic conversations | **specified**, not built (`AUDIO_PIPELINE.md`) | consent → VAD → ASR | `OBSERVED` for the transcript, `INFERRED` for extraction |
| Telegram | **specified**, not built (`TELEGRAM_INTEGRATION.md`) | TDLib, own API keys, user session | `OBSERVED` for incoming, plus sender identity |
| Other messengers (WhatsApp, Instagram, SMS) | **not designed beyond this sentence** | share-sheet import first; a notification listener only if the user opts in per app | `OBSERVED`, lower confidence on threading |

A messenger that is not Telegram is *not* promised. Share-sheet import ("share this chat into Karin") is the
honest first mechanism: it needs no special access, works offline, and cannot silently scrape.

## 6. Budgets on a 12 GB phone

| Stage | Target | Ceiling |
|---|---|---|
| VAD | <1 % CPU while idle-listening | 3 % |
| ASR | ≤0.5× realtime for `whisper-small` int8, arm64 | 1.0× |
| Storage per hour of speech | ~30 KB transcript, PCM deleted in ≤60 s after ASR | 200 KB |
| Daily batch (extraction + summaries) | ≤10 min while charging | 30 min |
| Thermal | pause capture above 42 °C battery | stop at 45 °C |

## 7. What is honest today

- Built and compiled: chat, encrypted card store, bilingual tokenizer, Persian-aware search, prompt assembly.
- Specified, not built: mic capture, VAD, ASR, diarization, timeline levels, Telegram, extraction from real
  sources.
- Unverified on a device: everything in §3 and §4 — `TEST_RESULTS.md` TR-40…TR-45 are BLOCKED until a phone
  runs it.

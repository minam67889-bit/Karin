# ADR-0005 — TDLib built by us from a pinned commit

**Status:** Accepted · 2026-12-09

## Context
Fixed decision: TDLib. Stage 1 verified: **BSL-1.0** licence (commercial-friendly, attribution only), official Android build scripts (`example/android`), Java/JNI interface, **no GitHub releases** (versioning by commit). Community prebuilt TDLib AARs exist but are 4–12★ repositories.

## Decision
Build TDLib in our CI from a pinned commit via Docker, interface `Java`, ABIs `arm64-v8a` (+`x86_64` dev), `min_api 31`; publish the AAR to a workspace-local Maven repo; record `sha256`. Never consume third-party prebuilt TDLib binaries.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| Community prebuilt AAR (`AkashPriyadarshii/tdlib-android`, `EasyTDlib`) | a native blob from a 4–12★ repo would hold the user's entire message archive; unacceptable trust boundary |
| Telegram-Android / Telegram-FOSS source | GPL-2.0 (contaminates the product); Telegram-FOSS is stale since 2024-08 |
| Telegram Bot API | cannot read a user's personal history |
| Hand-rolled MTProto | enormous, unnecessary, and security-critical |

## Consequences
- CI must own a native toolchain job (Docker image pinned by digest) and a reproducible-build check.
- Upgrade = deliberate pin bump + device test (auth, history paging, edits/deletes, `FLOOD_WAIT`).
- OpenSSL version choice affects size (~1.1.1 static is smaller) and must be re-evaluated for support status at build time.
- Policy risk is **not** a licence risk: `api_id` ownership and ToS on account automation need legal review (D-022).

## Verification
`docs/TELEGRAM_INTEGRATION.md` §9 tests; artefact hash recorded in `docs/BUILD_AND_RELEASE.md`.

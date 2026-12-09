# ADR-0013 — Local-only by construction; one network module, policy-guarded

**Status:** Accepted · 2026-12-09

## Context
"No cloud inference, no telemetry, no raw personal data leaving the device." Two network paths are unavoidable: TDLib's MTProto transport and model downloads. A blanket "no INTERNET permission" claim is therefore false and would be dishonest.

## Decision
- Exactly two outbound capabilities, both inside narrow modules (`:sync-telegram` for MTProto; the downloader inside `:engine-llm`/`:core-platform`).
- A `NetworkPolicy` guard active in debug/instrumented builds (wrapped `SocketFactory` + StrictMode) that fails any socket opened outside an active sync/download job.
- No `WebView`, no analytics, no crash uploader, no update check, no time server, no font/asset CDN.
- Manifest: `usesCleartextTraffic=false`, system CAs only (no user CAs → no MITM proxy in release), all components `exported=false`.
- The in-app privacy screen states precisely what leaves the device (Telegram protocol traffic, model downloads) rather than implying nothing does.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| Separate "network" APK / module installed on demand | over-engineering; a module boundary plus tests achieves the same with less user friction |
| Claiming "no network permission" | false: Telegram would not work |
| Relying on user discipline (settings toggle) | not a control |

## Consequences
- Instrumented tests can assert "zero sockets during chat/search/memory" — a concrete, checkable privacy property.
- Any future feature wanting network must add a module and amend this ADR; that friction is intended.
- Model downloads must show progress and be cancellable (they are the one long network operation).

## Verification
`THREAT_MODEL.md` §7 criterion 8; CI lint rule for network APIs outside allowed modules.

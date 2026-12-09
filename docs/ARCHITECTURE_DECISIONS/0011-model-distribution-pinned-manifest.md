# ADR-0011 — Signed model manifest, user-initiated downloads, no auto-update

**Status:** Accepted · 2026-12-09

## Context
The app must work with zero models installed and must never surprise the user with network activity or a model swap. Model files are large (2–2.5 GB), are a native-parser attack surface (GGUF/ONNX), and carry their own licences (unverified in Stage 1 because Hugging Face was unreachable).

## Decision
- A **signed manifest** (Ed25519 via Tink, public key compiled in) is the only source of model descriptors: id, role, sha256, size, quant, ctx, licence id + URL, mirrors.
- **User-initiated downloads only**; resumable; verified by SHA-256 on completion and on every load (cheap mtime/size check + full hash per app version).
- Content-addressed storage `models/<sha256>.gguf`, read-only.
- Licence shown and accepted before download; acceptance recorded.
- Local user-supplied GGUF allowed only as "unverified model" with explicit warning and mandatory hash confirmation.
- **No auto-update of models**; a new manifest requires an app update.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| Auto-download on first launch | violates "no mandatory cloud", consumes GB of metered data without consent |
| Remote config / dynamic manifest | a network-controlled code path that can swap the model under the user; rejected |
| TOFU on first download | a MITM on first fetch becomes permanent |
| Model files inside the APK | 2.5 GB APK, no way to update, blocks users with small storage |
| Third-party model URLs entered by the user | unbounded attack surface; still possible, but marked unverified |

## Consequences
- Release cadence is coupled to the model catalogue (acceptable; the app is small).
- Users on slow connections need a visible download manager with pause/resume and storage pre-check.
- A manifest signature failure disables *downloads* only; existing local models keep working (graceful).

## Verification
Tamper tests (`TEST_STRATEGY.md` §9); model registry unit tests; S-03 measures verification cost on a 2.4 GB file (hash must not delay load by more than ~2 s on the Pura 70).

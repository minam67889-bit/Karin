# ADR-0012 — Keystore KEK → DEK hierarchy, optional passphrase layer

**Status:** Accepted · 2026-12-09

## Context
Requirements: encrypted DB, encrypted blobs, no plaintext keys on disk, unlock gated by biometrics. The device is a HarmonyOS 4.2 phone (API 31) whose Keystore is hardware-backed in practice but must not be assumed StrongBox-class.

## Decision
```
Keystore KEK (AES-256-GCM, setUserAuthenticationRequired for the biometric mode)
   ├─wraps─▶ DEK_db     (SQLCipher raw key)
   ├─wraps─▶ DEK_blobs  (master for per-file Tink DEKs)
   └─wraps─▶ DEK_tdlib  (TDLib database key)
```
- "Standard" mode: device unlock gates the KEK.
- "High security" mode: additionally require a passphrase; `DEK_db` wrapped by both (Argon2id-derived and Keystore-wrapped) — needing either alone is insufficient.
- Keys are `ByteArray`/`CharArray`, zeroed after use; never `String`, never in `Bundle`, never logged.
- Rotation: `PRAGMA rekey` for the DB; rewrap for blobs; TDLib key change may require re-login (unknown, S-04).

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| `EncryptedSharedPreferences` | deprecated; hides the hierarchy we need to reason about |
| Passphrase-only (no Keystore) | weaker: a passphrase can be keylogged and offers no hardware binding |
| Keystore-only (no passphrase option) | no way to get "phone seized while unlocked" resistance; the optional layer is the answer |
| Storing the DB key in native code/build | trivially extractable |
| libsignal keystore abstractions | AGPL-3.0 and unnecessary |

## Consequences
- Key loss = data loss (biometric re-enrolment invalidates the KEK). Must be designed and disclosed (D-023): optional encrypted recovery kit.
- Locked state must close TDLib and stop services, or the "locked app" is a fiction.
- Argon2id availability on API 31 needs verification (D-036); PBKDF2 ≥600k is the fallback.

## Verification
`THREAT_MODEL.md` §7 criteria 1, 3, 9; instrumented tests for lock/unlock, rekey, invalidation.

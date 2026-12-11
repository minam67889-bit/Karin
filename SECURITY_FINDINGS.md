# SECURITY_FINDINGS

**Project:** Karin · **Stage:** 3 (M1) · **Date:** 2026-12-09
**Scope of this review:** static review of the code written in M1 plus the manifest/build posture.
**No dynamic testing was possible** (no build, no device). Findings are therefore *design-time*.

Severity: **HIGH / MEDIUM / LOW / INFO**. Status: **OPEN / MITIGATED-IN-DESIGN / ACCEPTED / FIXED**.

| ID | Sev | Finding | Status | Notes |
|---|---|---|---|---|
| SF-01 | INFO | `INTERNET` is declared (for TDLib) while no network code exists. | **ACCEPTED (superseded by SF-12)** | The permission is broader than today's behaviour; the compensating control is that nothing in the APK opens a socket, and `NetworkPolicy` denies every purpose. |
| SF-02 | MEDIUM | `KeystoreKeyProvider` initialises the key hierarchy **without user authentication** unless `requireBiometric` is passed, and M1's unlock button passes `false`. | **OPEN** | A stolen unlocked device yields the DEK. Fix before M3: require biometric/device credential for unlock, with `setUserAuthenticationRequired(true)` and a `setInvalidatedByBiometricEnrollment` policy. |
| SF-03 | MEDIUM | Passphrase mode is refused by `require(...)`, which throws `IllegalArgumentException` — a caller could misread that as a transient failure. | **OPEN** (KI-11) | Should be a typed `KarinError.Permanent`/`UnsupportedOperation`. |
| SF-04 | LOW | `BlobCipher`'s streaming methods throw `UnsupportedOperationException`; callers that ignore it would lose data rather than leak it. | **ACCEPTED** for M1 | Correct failure direction (fail closed). Must be implemented before audio (KI-12). |
| SF-05 | INFO | Tool arguments are stored as **digests only** in the audit trail; the audit sink is in-memory and unbounded in M1. | **MITIGATED-IN-DESIGN** | In-memory sink is test-only; the Room-backed sink must cap rows and never store message bodies. |
| SF-06 | INFO | Prompt content is fenced as `<data id=… src=… trust=…>` and model output is constrained by a GBNF grammar generated from the *compiled-in* tool list. | **MITIGATED-IN-DESIGN** | Injection defence is layered: grammar (can't emit an unknown tool) → `ArgValidator` (no extra args) → `CapabilityGate` (deny by default) → confirmation → audit. Tests exist, unexecuted. |
| SF-07 | MEDIUM | `AgentGraph`'s `ConfirmationProvider` default is `AutoDeny`, but M1 ships no UI to approve anything, so every confirmation-requiring tool is effectively unusable. | **OPEN (product)** | Intentional safe default; approval UI arrives with M7. Do not flip the default to auto-approve "to make the demo work". |
| SF-08 | INFO | Backup and device-transfer are excluded for DB, files, `tdlib` and all shared prefs (`data_extraction_rules.xml` + `allowBackup=false`). | **MITIGATED-IN-DESIGN** | Verified statically by TR-10 (executed). Runtime verification of `adb backup`-style extraction is impossible on API 31+ without device testing. |
| SF-09 | LOW | `minSdk 31` + arm64-only + no WebView reduces attack surface, but the app will still be debuggable in `debug` builds — a debug APK must never be installed alongside real data. | **ACCEPTED** | Use `applicationIdSuffix .dev` (already set) and document that release builds are debug-disabled. |
| SF-10 | INFO | No telemetry, crash reporter or analytics SDK is present; `check-invariants.sh` fails if one is added. | **MITIGATED-IN-DESIGN** | Deliberate: on-device diagnostics only. |
| SF-11 | HIGH (risk, not defect) | **EMUI may kill the app mid-write.** Encrypted-DB integrity under abrupt kill is untested. | **OPEN** | M3/M8 must test process-kill during a transaction and during blob write; SQLCipher is crash-safe by WAL, but that is a claim until tested on EMUI. |

## Not yet reviewed (deferred, and therefore not claimed safe)

TDLib auth flow and session-key storage (M5), audio capture consent and retention (M6), model
download signature chain at runtime (M2), export file handling (M8), release signing and
`debuggable=false` verification (M8). These are **unreviewed**, not **clean**.
| SF-12 | LOW | **`INTERNET` permission added in M1** (user-authorised, prepared for TDLib) although no networking code exists. | **ACCEPTED WITH CONTROL** | `app.karin.app.net.NetworkPolicy` is the single allow-list (currently `false` for every purpose, empty host set); `check-invariants.sh` fails if the permission exists without it; SF-01's "cannot exfiltrate" claim is retired in favour of "no code can". Re-check at M5 when TDLib is linked: TDLib must talk only to Telegram DCs, and the APK must still contain no other HTTP stack. |
| SF-13 | INFO | Build provenance: the released APK is produced by GitHub Actions from a commit SHA, with the SHA-256 published in the release notes. | **MITIGATED-IN-DESIGN** | Anyone can hash the downloaded asset and compare; the APK is debug-signed, so this is integrity evidence, not authenticity. |
| SF-14 | MEDIUM | **Cleartext HTTP is now permitted** (`res/xml/network_security_config.xml`) so the app can reach the owner's speech server by IP (D-092). | **ACCEPTED WITH CONTROL** | The only HTTP client in the app is `RemoteAsrEngine`, and it exists only when the owner typed the address and the token; `NetworkPolicy.Purpose.SPEECH_SERVER` is the single switch that allows it. Audio to that server is not end-to-end encrypted — see KI-49; a domain + TLS removes the finding entirely, and the config file has a one-line switch for it. |
| SF-15 | LOW | **A bearer token is stored on the device** (encrypted with the same key as everything else) and sent as a header. | **ACCEPTED** | Never logged (`DiagnosticLog` records host, bytes and duration only); compared in constant time on the server; the server refuses to start with an empty token. |

## S-11 — the worker source carries a shared key, and a private key was uploaded (2026-12-11)

* `karin-worker.js` defines `KARIN_KEY_DEFAULT` in source. Any copy of that file is a credential. The patched
  copy lives at `server/karin-worker.patched.js` and is git-ignored; it is never committed, never attached to a
  release, and its key should be rotated once because the file has passed through chat uploads.
* A PEM private key (`aws-key.pem.txt`) also appeared in the uploads directory. It was not read, not copied into
  the repository, and not used. Anything that has been uploaded or pasted should be treated as disclosed: rotate
  it, and keep keys in the phone's encrypted store or in the platform's secret manager — never in a file that
  travels.

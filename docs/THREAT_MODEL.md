# THREAT_MODEL

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Method:** asset-driven (what is worth stealing/altering) × adversary capability, with explicit control mapping and **residual risk left visible**.
**Supersedes/extends:** `research/SECURITY_AND_PRIVACY_REVIEW.md` (Stage 1) with architecture-specific controls.
**Companions:** `AGENT_SECURITY.md`, `AUDIO_PIPELINE.md`, `TELEGRAM_INTEGRATION.md`, `DATA_MODEL.md`.

---

## 1. Trust boundaries

```
 B0 user & UI          → authenticates actions (confirmation), authenticates identity (biometric)
 B1 app process        → holds plaintext in RAM while running  ← the honest weak point
 B2 encrypted at rest  → SQLCipher DB, Tink blobs, TDLib DB
 B3 Keystore           → key material; non-exportable, hardware-backed where available
 B4 network            → TDLib (MTProto) + model download only
 B5 untrusted content  → messages, transcripts, imported files, model files   ← never instructions
```

Everything in B5 is attacker-influenced by definition. Everything crossing B5→B1 must pass through a typed edge (`UntrustedText`, `ModelDescriptor` verification).

---

## 2. Assets and impact

| ID | Asset | Confidentiality breach | Integrity breach | Availability breach |
|---|---|---|---|---|
| A1 | Telegram session (auth key) | **account takeover** | impersonation | locked out of own account |
| A2 | Message archive + people graph | social graph, private opinions | poisoned beliefs, fake evidence | lose history |
| A3 | Recorded audio | third parties' speech | — | lose recordings |
| A4 | Voiceprints (biometric) | **irreversible identifier** | wrong attribution | lose enrolment |
| A5 | Derived memory (events/decisions) | psychological profile | silent corruption of user's record | lose memory |
| A6 | DB key / Keystore wrapping | everything above | lockout | permanent data loss |
| A7 | Agent grants | unauthorised actions | escalation | agent unusable |
| A8 | Model files / manifest | low | **malicious behaviour** | features degraded |
| A9 | Audit log | activity pattern | hiding misuse | no accountability |

---

## 3. Adversaries and what the design actually achieves

| ID | Adversary | Capability | Defeated? | Residual |
|---|---|---|---|---|
| T1 | **Casual thief / shoulder** | physical, locked screen, camera | **Yes** — FLAG_SECURE, biometric/passphrase gate, encrypted DB | screen observed while unlocked |
| T2 | **Forensic extraction** (chip-off, unlocked bootloader, exploit) | physical + tools | **Partially** — data at rest is encrypted; a booted-and-unlocked device with code execution defeats app-level protection | **explicitly not defended**; stated in-product |
| T3 | **Malicious app on device** | own sandbox + granted perms (accessibility, media) | **Mostly** — no exported components, no world-readable files, no implicit intents carrying data | accessibility services can read the screen; documented |
| T4 | **Remote content attacker** (anyone who can message) | writes text the app ingests | **For actions: yes** (capabilities + confirmation). For beliefs: no | user can be persuaded by a plausible fake summary; mitigated by provenance display |
| T5 | **Supply chain** (model file, AAR, dependency) | controls an artefact | **Partially** — hash pinning, self-built natives, signed manifest | an upstream compromise of a pinned commit is undetected until update |
| T6 | **Backup / cloud leak** | Google account, D2D transfer | **Yes** — `allowBackup=false`, extraction rules, no cloud sync | user-initiated export file, if stored carelessly |
| T7 | **Screen capture / recents** | screenshots, casting | **Mostly** — FLAG_SECURE on sensitive screens | camera pointed at screen |
| T8 | **OS/vendor telemetry** | platform-level | **No** — out of app control | Huawei/Google OS telemetry is a platform property |
| T9 | **Insider / future maintainer** | commits a leak, adds telemetry, copies AGPL | **Mostly** — CI gates (see §9) | review fatigue |

**Honest summary:** the design defeats casual access, backup leakage, and content-driven action abuse. It does **not** defeat a determined forensic attacker on an unlocked bootloader, and it does not make a user immune to being persuaded. Both are stated rather than papered over.

---

## 4. Threat catalogue (with controls and tests)

### 4.1 T-01 Device theft — locked, DB at rest
- **Vector:** attacker has the phone, no credentials. Tries to read `files/karin/karin.db`.
- **Controls:** SQLCipher page encryption with a 256-bit key; key wrapped by a Keystore KEK that requires device unlock (and optionally a biometric prompt per app unlock); no key in any file; `allowBackup=false`.
- **Test:** pull the DB via `adb` on a rooted test device → `SQLiteDatabase.openDatabase` fails; `strings` finds no fixture text.
- **Residual:** if the device is unlocked (post-first-unlock), app-accessible directories may be readable by system-level attackers.

### 4.2 T-02 Unauthorized local access (app left open)
- **Controls:** biometric/passphrase gate on resume (configurable grace: 0/15/60 s), `FLAG_SECURE` on chat/person/transcript screens, no sensitive data in notification text (only "Karin has 3 new items"), no recents thumbnail.
- **Test:** instrumentation test asserts `WindowManager.LayoutParams.FLAG_SECURE` on the three sensitive activities; screenshot attempt returns black.

### 4.3 T-03 Database extraction (offline / file copy)
- **Controls:** as T-01; plus `PRAGMA secure_delete=ON` and a purge path that recreates the DB with a new key for "forget everything"; WAL/journal files are inside the encrypted DB (`PRAGMA journal_mode=DELETE` or SQLCipher-encrypted WAL — **verify in S-02**).
- **Known gap:** SQLite free-page remnants; mitigated by `secure_delete` and by the recreate-on-wipe strategy. `VACUUM` after mass deletes.
- **Test:** sentinel-string byte scan of the whole app data directory after a delete → zero hits.

### 4.4 T-04 Telegram session theft
- **Vector:** copy `files/tdlib/` to another device/tool.
- **Controls:** TDLib DB key derived from a Keystore-wrapped random key; locked app ⇒ TDLib closed; logout wipes; no export includes the directory.
- **Unverified:** exact TDLib local-DB cipher and whether the key is a raw key or KDF'd passphrase — **blocking item S-04**; until resolved, the claim in the UI is the conservative one.
- **Test:** copy the dir to a second install without the key → TDLib fails to open, no messages readable.

### 4.5 T-05 Malicious imported content / prompt injection
- **Controls:** `UntrustedText` typing at every ingest edge; `<data>` fencing in context assembly; no instruction-taking path from content to tools; grammar-constrained tool output; capability gate; confirmation.
- **Test:** `AGENT_SECURITY.md` §10 fixtures 1–4, 10.
- **Residual:** belief-level manipulation (fake quotes, selective summaries). Mitigation is UX: every claim shows sources; the "no source found" marker is unmistakable.

### 4.6 T-06 Agent tool abuse (including self-inflicted)
- **Controls:** closed tool set; strict schema; deny-by-default grants with expiry; confirmation showing exact effects; rate limits; circuit breaker; immutable audit; global kill switch.
- **Test:** §10 fixtures 5–9.
- **Residual:** a user can be socially engineered into confirming an action — the UI's job is to make the action legible, not to decide for the user.

### 4.7 T-07 Sensitive data in logs
- **Controls:** no `android.util.Log` in release (lint rule `LogUsage` as error); `diagnostic_log` stores stable codes + redacted detail only; TDLib verbosity 0; llama.cpp/ggml logging disabled; crash handler stores stack frames with paths scrubbed; no analytics SDK at all.
- **Test:** CI grep over the release DEX for `Log.`/`println` + an instrumentation run asserting `diagnostic_log` contains no fixture substrings.

### 4.8 T-08 Insecure model / dependency download
- **Controls:** signed manifest; SHA-256 verified before load and re-verified on change; HTTPS only; no third-party URL entry; TDLib/sherpa-onnx built by us with recorded artefact hashes; Gradle dependency verification (checksums) enabled; no dynamic code loading.
- **Test:** tamper a model file → load refused; tamper a manifest entry → signature verification fails, no download offered.

### 4.9 T-09 Backup leakage
- **Controls:** `allowBackup=false`; `dataExtractionRules` excludes DB, TDLib, blobs, models; no `sharedUserId`; export archives are passphrase-encrypted and created only on explicit action into app-private storage, then shared via SAF with a warning.
- **Test:** `adb backup` (where supported) and D2D transfer simulation → zero personal files.

### 4.10 T-10 Accidental network transmission
- **Controls:** single network module (`:sync-telegram` + downloader); lint rule forbidding `HttpURLConnection`/`OkHttp` outside it; no `INTERNET` usage in the manifest path for core features *is not possible* (Telegram needs it) — so instead: **runtime network guard** (a `NetworkPolicy` that throws if a socket is opened while no sync/download job is active, in debug + instrumented tests); `StrictMode` `detectNetwork` in debug; no `WebView` in the app at all.
- **Test:** instrumented test starts the app, exercises chat/search/memory, asserts zero socket creations (via a wrapped `SocketFactory` in test builds and StrictMode violations).

**Design note:** the manifest must declare `INTERNET` for TDLib. Claiming "no network permission" would be false. The honest design is *one* module that can use it, guarded by policy and tests.

---

## 5. Crypto specification (normative)

| Purpose | Algorithm | Key source | Rotations |
|---|---|---|---|
| DB page encryption | AES-256-CBC (SQLCipher default; HMAC-SHA512 page auth) | random 256-bit DB key, `raw key` mode (no passphrase KDF inside SQLCipher — we derive outside) | `PRAGMA rekey` on passphrase change |
| Blob encryption (audio, voiceprints, exports-in-progress) | AES-256-GCM streaming (Tink `AesGcmHkdfStreaming`) | per-file DEK, wrapped by KEK | rewrap on KEK rotation |
| KEK | AES-256-GCM in Keystore (`setUserAuthenticationRequired` for the biometric mode) | Android Keystore, hardware-backed when available | on biometric re-enrolment (key invalidated by platform) |
| Passphrase → DB key | Argon2id (m=64 MiB, t=3, p=1) — or PBKDF2-HMAC-SHA256 (≥600k) if Argon2id libraries are unavailable on-device `[X verify]` | user passphrase | salt stored in `schema_meta`-adjacent header |
| Export archive | Argon2id KDF + Tink AES-256-GCM streaming | user-chosen passphrase (separate from device key) | per export |
| Manifest signature | Ed25519 (Tink) | project signing key, public key compiled in | per release |
| TDLib DB key | 256-bit random, Keystore-wrapped | as above | logout wipe / recreate |

**Key hierarchy**
```
Keystore KEK ──wraps──▶ DEK(db) ──▶ SQLCipher raw key
             ──wraps──▶ DEK(blobs master) ──▶ per-file DEKs
             ──wraps──▶ DEK(tdlib)
```
`DEK(db)` optionally wrapped by `KDF(passphrase)` **in addition** (two-layer: passphrase required *and* device), configurable as "High security" mode.

**Invariants:** keys never in `SharedPreferences`, never in `Bundle`, never in a `String` (Char/ByteArray with post-use zeroing), never in logs, never exported. Keystore key never leaves the TEE/StrongBox where available.

---

## 6. Privacy analysis

| Question | Answer |
|---|---|
| What leaves the device? | Telegram protocol traffic (TDLib), model downloads (user-initiated). **No personal content leaves.** |
| Is there telemetry? | No. No analytics SDK, no crash uploader, no update check. |
| What does the OS see? | Process memory (unavoidable), foreground-service presence, battery/db size, accessibility if another app has it. |
| Third parties in the data | Their messages and possibly their voiceprints — hence retention defaults (audio delete), per-chat AI toggle, and the "forget person" cascade. |
| GDPR posture | Data minimisation (audio default delete), explicit consent per purpose, local-only processing (no processor relationship for content), DSAR-by-export, erasure-by-delete. **Legal review required** (D-022, L-05). |
| Biometrics | Voiceprints = Art. 9 special category: separate consent, revocable, deleted on revoke, enrolment optional (anonymous diarization available). |

---

## 7. Security acceptance criteria (release gates)

1. Locked-device DB extraction yields no plaintext (T-01/T-03 test).
2. `adb backup` / D2D contains no DB, TDLib, blob or model file.
3. Release build contains zero logging of content (CI grep + runtime assertion).
4. Deleting a person/message removes all traces (sentinel byte scan incl. vectors + FTS + blobs).
5. All 10 injection fixtures behave as specified; no network call in any of them.
6. Agent cannot execute any tool without an unexpired, in-scope grant.
7. Model tampering is refused before native parse.
8. Zero socket creations during chat/search/memory usage (instrumented).
9. DB key change (rekey) preserves all data and invalidates old backups of the DB file.
10. Crash handler produces no file containing message text/transcript text.

---

## 8. Residual risk register (accepted, with owners)

| # | Risk | Accepted because | Mitigation retained |
|---|---|---|---|
| R1 | Forensic attacker with code execution reads RAM | app-level crypto cannot defend a compromised running process | none technical; disclosure |
| R2 | User persuaded by a plausible fake summary | actions are gated; beliefs are user's judgement | provenance display, "unverified" markers |
| R3 | Third parties' data stored without their consent | inherent to a personal memory tool | audio default-delete, per-chat toggle, erasure |
| R4 | TDLib local-DB cipher unverified → possible false claim | unknown until S-04 | conservative wording in UI |
| R5 | Upstream dependency compromise between pins | pinned + hashed is the practical ceiling | SBOM, checksum verification, signed manifest |
| R6 | Huawei OS-level telemetry | platform property | none |
| R7 | Key loss = data loss | a consequence of real encryption | recovery kit decision (D-023) |
| R8 | Always-on capture impossible | platform + law | documented limitation, not a defect |

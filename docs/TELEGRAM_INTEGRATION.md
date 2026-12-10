# TELEGRAM_INTEGRATION

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Scope:** authentication, session/key handling, full-history backfill, incremental sync, mapping to the domain model, failure handling, logout/wipe, policy constraints.
**Related:** ADR-0005, `DATA_MODEL.md` §3.3, `THREAT_MODEL.md` §4 (session theft).

---

## 1. Verified facts this design rests on

| Fact | Evidence |
|---|---|
| TDLib is **BSL-1.0** (permissive, commercial OK) | `tdlib/td/LICENSE_1_0.txt` `[V]` |
| Official Android build scripts exist; requires `android-34` platform + CMake 3.22.1; supports Docker build; configurable ABIs/min-API; OpenSSL 1.1.1 default | `example/android/README.md` `[V]` |
| **No GitHub releases** — versioning is by commit | `releases/latest` → 404 `[V]` |
| TDLib "takes care of all network implementation details, **encryption and local data storage**" | `README.md` `[D]` — exact cipher/mode **unverified** `[X]` |
| Java/JNI interface is first-class | `example/java/` with `td_jni.cpp` `[V]` |
| Community prebuilt AARs exist but are 4–12★ | e.g. `AkashPriyadarshii/tdlib-android` `[V]` — **rejected** |

**Therefore:** build TDLib ourselves from a pinned commit, in our CI, and publish the artefact hash in-repo. Never consume a third-party native blob for the component that holds the user's entire message archive.

---

## 2. Build & pinning

```yaml
tdlib:
  commit: <pinned-sha>            # recorded in DEPENDENCIES.md and BUILD_AND_RELEASE.md
  interface: Java                 # JNI + generated TdApi classes
  abis: [arm64-v8a, x86_64]
  min_api: 31
  openssl: system-vendored-or-pinned   # decide at build time; 1.1.1 is smaller but check support window
  artifact: tdlib-<sha>-<abis>.aar
  sha256: <recorded>
```

Build recipe (from the official `example/android` flow): `check-environment.sh` → `fetch-sdk.sh` → `build-openssl.sh` → `build-tdlib.sh`, or `docker build --output tdlib .` **[V]**. CI does this once per pin and caches the AAR; the app never builds TDLib at developer-machine time (nothing worse than a "works on my machine" native dependency).

**Upgrade policy:** bump the pin deliberately, run the TDLib integration test suite (auth, page fetch, edit/delete, FLOOD_WAIT), record the new hash. No automatic following of master.

---

## 3. Authentication

```mermaid
stateDiagram-v2
  [*] --> Idle
  Idle --> WaitPhone: user enters number
  WaitPhone --> WaitCode: TDLib sends code
  WaitCode --> WaitPassword: 2FA required
  WaitCode --> Ready: no 2FA
  WaitPassword --> Ready: correct
  Ready --> Closing: logout
  Closing --> Idle: local DB wiped
  WaitCode --> Failed: bad code / expired
  Failed --> WaitPhone: retry with backoff
```

Rules:
1. **Phone number is the only input we keep** (needed to re-auth); stored in encrypted settings, never logged.
2. **Codes and 2FA passwords are passed straight to TDLib** as `CharArray`/`String`, used once, then dropped. **Never persisted**, never in `SavedStateHandle`, never in diagnostics.
3. **`api_id`/`api_hash`** come from our own Telegram application registration, injected at build time as `BuildConfig` fields. They identify the *app*, not the user; still kept out of logs and out of the export archive.
4. **Session encryption key**: 256-bit random, generated on first login, wrapped by the Keystore-held KEK (same hierarchy as the DB key, ADR-0012), passed to TDLib via `TdApi.SetTdlibParameters { database_encryption_key }`. It never leaves the device.
5. **Locked-app behaviour:** if the DB is locked, TDLib is not initialised at all (no sync, no notifications) until unlock. Prevents a locked app from still being a live Telegram client.
6. **No SMS auto-read, no accessibility tricks.** If the OS autofills the code, fine; we never read SMS ourselves.

---

## 4. Synchronisation

### 4.1 Scope (fixed decision: *all chats and history available to the account*)

```
Phase A  getChats(limit=∞)            → chat rows, ai_enabled=1 for PRIVATE/GROUP/SUPERGROUP/SAVED
Phase B  per-chat: getChatHistory     → paginated from newest backwards (from_message_id, offset, limit=100)
Phase C  continue until chat.history_available=false or first message of chat reached
Phase D  incremental: updateNewMessage / updateDeleteMessages / updateMessageEdited / updateChatTitle …
```

- **Priority order** (so the product is useful in minutes, not days): chats with recent activity first, then by `last_message_date`; within a chat, newest → oldest. A "recent slice" pass (last 200 messages per active chat) completes first, then the deep backfill runs in the background. This is a deliberate inversion of a naive full-backfill and is the difference between "usable" and "indexing for 3 days".
- **Budgeting:** ingest into SQLite + `search_doc` immediately (FTS usable); extraction and embedding are deferred to the pipeline (`MEMORY_ENGINE.md` §7).
- **Throttling:** ≤ 3 concurrent `getChatHistory` calls; back off on `FLOOD_WAIT_x` to `x` seconds + jitter; never retry a failed request more than 3 times per session.
- **Resumability:** per-chat cursor in `sync_state` (`oldest_loaded_msg_id`), committed in the same transaction as the messages themselves. Killing the process loses at most one page.

### 4.2 Incremental updates
`updateNewMessage` while a service is alive; otherwise the gap is filled on next start via `getChatHistory` from `newest_loaded_msg_id - 1`. Edits update the row and bump `content_hash`; deletions tombstone and cascade through provenance (`DATA_MODEL.md` INV-5).

### 4.3 Media policy
| Kind | v1 behaviour |
|---|---|
| Text / caption | ingested (caption is the text) |
| Photo/video/document | **metadata only** (type, size, caption); file not downloaded |
| Voice notes | optional (off by default): downloaded on demand when the user opens the message, then transcribed locally |
| Stickers/GIFs/service | skipped (counters only) |

Rationale: media ingestion would multiply storage and give the memory engine little text; voice notes are the one exception with real value, and they are gated by an explicit per-chat toggle.

### 4.4 What we do *not* do
- No forwarding/reading of *other* users' private chats (impossible and not desired).
- No secret chats (they are device-bound and unsupported by TDLib's history model for this purpose).
- No sending messages in v1 (the `send_message` tool exists only behind a `DESTRUCTIVE` capability and is off by default; see `AGENT_SECURITY.md`).
- No scraping of public channels the account has not joined.

---

## 5. Mapping TDLib → our model

| TDLib | Ours | Notes |
|---|---|---|
| `chat.id` (int64) | `chat.tg_chat_id` (unique) | never a primary key |
| `message.id` | `message.tg_message_id` | unique with `chat_id` |
| `message.senderId` (userId/chatId) | `person_identity(provider='TELEGRAM')` → `person` | create stub person on first sight |
| `message.date` | `sent_at` (UTC) | `device_at` = our clock at ingest |
| `message.editDate` | `edited_at` | triggers re-extract |
| `formattedText` / `text` | `message.text` | plain text only; entities dropped in v1 (kept in `kind` metadata if needed) |
| `message.replyTo` | `reply_to_message_id` | nullable, may reference an unsynced message → store raw id, resolve later |
| `updateDeleteMessages` | `deleted_at` | tombstone + provenance cascade |

**Sender → person resolution rules:** (1) `person_identity` hit → use it; (2) username match to an existing alias → propose, do not auto-merge (name collisions are common); (3) else create a stub person with `display_name` = TDLib title, `review_state` = unconfirmed. Identity is *ours*, so a user can merge two accounts into one person without touching Telegram ids.

---

## 6. Security specifics

| Control | Implementation |
|---|---|
| Session storage | `files/tdlib/` (app-private), DB key from Keystore-wrapped DEK |
| Logging | TDLib verbosity **0** in release; `SetLogStream` to a null/redacted stream; CI greps for `setLogVerbosityLevel` > 0 in release paths **[X verify]** |
| Export | TDLib directory **never** included in `.karin` export or Android backup |
| Lock | locked app ⇒ TDLib closed (`Close`), key released, service stopped |
| Logout | `LogOut` → wait for `AuthorizationStateClosed` → delete `files/tdlib` → cascade delete derived data (with confirmation and a report) |
| Forensics | documented in `THREAT_MODEL.md` that a copied `files/tdlib` without the Keystore-wrapped key is useless — **contingent on the unverified question below** |

**Unverified and blocking (S-04):** which cipher/mode TDLib uses for its local DB, whether the "database encryption key" is a passphrase (KDF'd internally) or raw key material, and whether changing it requires re-login. Until answered, the claim "Telegram data is encrypted at rest" is stated as *"TDLib encrypts its local database; our key is Keystore-protected"* — precise, not inflated.

---

## 7. Policy reality (this is a product constraint, not a bug)

- **`api_id` ownership:** we must register our own Telegram application. Users cannot bring their own; that is both a policy and a security decision.
- **Userbot territory:** programmatic reading of a user's own history at this scale sits in a grey zone. **Legal review required before Phase 2 ships** (`KNOWN_LIMITATIONS.md` L-02, `DECISIONS.md` D-022).
- **Rate limits are not negotiable:** `FLOOD_WAIT` can be hours for aggressive clients. The sync design must look "slow but honest" rather than "fast and banned".
- **No push without GMS/HMS:** message arrival while the app is closed is *not* real-time on this device class. The UI must say "last synced 12 minutes ago", not pretend to be live.
- **Account risk:** an app that reads a lot of history can trip anti-spam heuristics and, in the worst case, get an account limited. The product must warn once, clearly, and let the user choose conservative settings (e.g. "sync last 12 months only").

---

## 8. Failure matrix

| Condition | Detection | User-visible behaviour |
|---|---|---|
| No network | TDLib `Error 500`/connection state | banner "Telegram needs network"; all local features unaffected |
| `FLOOD_WAIT_x` | `TdApi.Error` code 429 | "Telegram asked us to wait X minutes"; auto-resume |
| Auth key revoked (logged out elsewhere) | `AuthorizationStateClosed` | "You were signed out — sign in again"; local data kept, marked stale |
| Phone number changed | re-auth required | local data kept |
| Chat inaccessible (left/banned) | `Error 400 CHAT_NOT_FOUND` | mark chat `deleted_at`, keep already-ingested data with a note |
| Disk full mid-backfill | pre-flight check + `SQLiteException` | pause sync, keep cursor, notify |
| TDLib crash (native) | watchdog | restart once, mark `FAILED(TDLIB_CRASH)`, disable sync until user action |
| Clock skew | `sent_at` far in future | clamp to `device_at`, flag in diagnostics |

---

## 9. Test plan (see `TEST_STRATEGY.md` for the harness)

1. **Auth**: happy path, wrong code, wrong 2FA, cancel, re-auth after logout.
2. **Backfill**: 10k-message fixture account → cursor accuracy, resume after kill at 3 random points, duplicate-free (`UNIQUE` violation count = 0).
3. **Incremental**: new message, edit, delete, chat title change — all reflected within one sync cycle.
4. **Throttle**: simulated `FLOOD_WAIT` → no retry storm (assert request rate).
5. **Isolation**: assert no `TdApi` type escapes `:sync-telegram` (arch unit test).
6. **Wipe**: logout → `files/tdlib` empty, derived rows gone, sentinel scan clean.
7. **Encryption**: open TDLib DB file with a hex editor; assert no plaintext message body (this test *fails loudly* if the encryption question is answered badly).

## 9. Build status and what is still unproven (2026-12)

`libtdjson.so` is real and reproducible: `.github/workflows/tdlib.yml` builds TDLib **v1.8.71** for
`arm64-v8a` (API 31, NDK 27, OpenSSL 3.0.15 static, `tdjson` target only) and publishes
`tdlib-arm64.tar.gz` to the `tdlib-arm64` release. `build.yml` restores it, links it through
`app/src/main/cpp/CMakeLists.txt` and copies it into `jniLibs` explicitly.

Four failures had to be fixed to get there, each of which had been reported as "the cross-compile":

| Failure | Real cause |
|---|---|
| `Unsupported options: no-apps`, then `no-docs` | OpenSSL 3.0 rejects any option it does not document; the options did not exist. `build_libs` already skips apps and docs. |
| `$ANDROID_NDK_ROOT=… is invalid` | No NDK at that path on the runner; OpenSSL reports a missing NDK that way. |
| `Unknown arguments specified … "hwaddress" IN_LIST "ANDROID_SANITIZE"` | The NDK's `flags.cmake` uses `IN_LIST` without setting CMP0057, and toolchain files have their own policy scope. |
| `no such file or directory: …/tdutils/generate/auto/mime_type_to_extension.cpp` | TDLib generates C++ with a **host** tool; generation must run before the Android configure (`-DTD_GENERATE_SOURCE_FILES=ON`). |

Unproven at runtime (needs a device): the authorization handshake against the real API pair, the
`td/db` directory layout inside app-private storage, and whether the sync pacing keeps a large account
inside Telegram's flood limits. The JNI signatures themselves *are* verified on every push by
`scripts/check-jni.sh` against the same header the build links (D-075).

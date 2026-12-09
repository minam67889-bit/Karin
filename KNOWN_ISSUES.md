# KNOWN_ISSUES

**Project:** Karin · **Stage:** 3 (M1) · **Date:** 2026-12-09
Severity: **S1** blocks the milestone · **S2** blocks a later milestone · **S3** cosmetic/quality.

| ID | Sev | Issue | Impact | Mitigation / next step |
|---|---|---|---|---|
| KI-01 | S1 | **No build toolchain in this environment** (no JDK, Gradle, SDK, NDK, CMake, Maven). Nothing has been compiled; no APK exists. | The entire M1 "build" acceptance criterion is unmet. | `scripts/verify-toolchain.sh`; `ci.yml` build job on a real runner; first compile pass is the next action. |
| KI-02 | S1 | **Room 3 + SQLCipher never compiled together.** Entities use `androidx.room3` annotations; SQLCipher supplies `SupportOpenHelperFactory`. Version/compat and FTS5 availability are unverified. | Storage milestone (M3) cannot start until this works. | Spike S-02: minimal Room 3 + SQLCipher project on API 31, `PRAGMA cipher_version`, FTS5 probe. Fallbacks: Room 2.7 + SQLCipher, or SQLCipher without Room. |
| KI-03 | S1 | **No ONNX Runtime / embedder AAR.** `OnnxEmbedder` throws; `HashEmbedder` is not semantic. | Retrieval quality cannot be measured; semantic search is a stub. | Spike S-05: pin an ORT Android artefact, benchmark a 384-d model on device. |
| KI-04 | S1 | **`jni_bridge.cpp` generation loop is a `TODO(S-01)`.** Load path only. | LLM streaming is not functional; every "streams tokens" claim is a design claim. | Spike S-01 against llama.cpp `5e01c72…`; compare against the official Android example; then measure. |
| KI-05 | S2 | **Expected first-compile errors** — `explicitApi()` warnings, `ValidatedArgs` casts, `KarinClock` usage in `AgentSecurityTest`, Room 3 annotation imports, Compose `stringResource` imports. | The suites are assertions-by-inspection. | Treat as normal first-compile work; do not "fix" by deleting tests. |
| KI-06 | S2 | **No Gradle wrapper jar committed.** `./gradlew` cannot run. | Build is not reproducible from a clean clone. | Generate once with a real Gradle (`gradle wrapper --gradle-version 8.11.1`) and commit the jar + scripts. |
| KI-07 | S2 | **`AppGraph.database` is `null`.** No code path opens the encrypted DB yet. | The app stores nothing; unlock only exercises the key hierarchy. | Wire `KarinDatabase.factory(dbKey)` after unlock (M3), with a test for wrong-key failure. |
| KI-08 | S2 | **No `INTERNET` permission and no TDLib.** Telegram is a planning state machine only. | M5 is unstarted by design. | Add permission together with `NetworkPolicy` + `:sync-telegram` (ADR-0013), never before. |
| KI-09 | S2 | **No foreground service / notification yet** (recording arrives with M6). | No audio capture, no FGS types declared. | Add service + `FOREGROUND_SERVICE_MICROPHONE` with M6, including the visible-controls requirement. |
| KI-10 | S3 | Model-weight licences still unverified (`huggingface.co` unreachable): see `KNOWN_LIMITATIONS.md` L-06 / `DECISIONS.md` D-034. | No default model may ship. | Verify per-model licence before shipping any GGUF; keep `assets/models.json` unsigned/empty meanwhile. |
| KI-11 | S3 | `KeystoreKeyProvider` passphrase path `require(passphrase.isNullOrEmpty())` — a non-empty passphrase throws instead of being ignored. | Confusing if a caller passes one. | Implement Argon2id optional path (D-023) or return a typed `UnsupportedOperation`. |
| KI-12 | S3 | `BlobCipher` buffers whole files; streaming AEAD throws. | Large audio blobs would OOM if used. | Implement Tink streaming AEAD before M6 audio lands. |
| KI-13 | S3 | `KNOWN_LIMITATIONS.md` (L-01…L-20) was written pre-implementation; items now covered by code (e.g. "no crash recovery") should be re-worded. | Slight doc/reality drift. | Reconcile at the end of M1 review. |

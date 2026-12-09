# BUILD_AND_RELEASE

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Target:** single signed APK, `arm64-v8a`, `minSdk 31`, no GMS, sideload-first distribution.

---

## 1. Build flavours

| Flavour | Purpose | Differences |
|---|---|---|
| `dev` | day-to-day development | debug signing, StrictMode, `NetworkPolicy` strict, fixture models, no R8, `x86_64` included for emulator |
| `bench` | measured spikes | same as dev + bench harness, thermal logging, fixed thread counts |
| `release` | shipped APK | R8 full mode + resource shrinking, `debuggable=false`, `allowBackup=false`, `FLAG_SECURE`, no logging, no fixture data, `arm64-v8a` only |

**No `staging`/`prod` split by URL** — there are no servers. The only build-time variables are: TDLib `api_id`/`api_hash`, manifest-signing public key, and the model-registry signature.

---

## 2. Native components

### 2.1 llama.cpp
```cmake
# Gradle externalNativeBuild → CMakeLists at :native-llama
set(GGML_OPENMP      ON)      # arm64
set(GGML_CPU_KLEIDIAI ON)     # gated on S-03 result
set(GGML_NATIVE      OFF)     # cross-compile correctness
add_subdirectory(llama.cpp)   # pinned commit
add_library(karin_llm SHARED jni_bridge.cpp)
```
- Pin by commit in `native/llama/UPSTREAM` (`commit=<sha>`, `tag=…`); update deliberately with a device bench before merging.
- Build only the targets needed (`llama`, `ggml`, `ggml-cpu`) — not `server`, `cli`, `examples`, `tests`.
- **ABI matrix:** `arm64-v8a` (release), `x86_64` (dev only). The upstream demo refuses other ABIs `[V]`; we mirror that with an explicit CMake `FATAL_ERROR` so nobody wastes a day on `armeabi-v7a`.

### 2.2 sherpa-onnx
- Consume the AAR built from the **pinned tag** using the upstream recipe (`android/SherpaOnnxAar`) `[V]`; do not consume Maven snapshots.
- Record `sha256` of the AAR and of the model files in `native/speech/CHECKSUMS`.
- Strip debug symbols; verify the resulting `.so` size against the size budget (`DEPENDENCIES.md` §6).

### 2.3 TDLib
- CI job (Docker, pinned image digest): `docker build --output tdlib .` with build args `TDLIB_INTERFACE=Java`, `ANDROID_NDK_VERSION`, `OPENSSL_VERSION`, ABIs `arm64-v8a` (+`x86_64` dev).
- Output: `tdlib.aar` + generated `TdApi` classes → published to a **local Maven repo inside the CI workspace**, consumed by `:native-tdlib`.
- `sha256` recorded; the AAR is **never** fetched from a third party `[V]` (a 4–12★ prebuilt native blob holding the user's whole message archive is not an acceptable trust boundary).

### 2.4 SQLCipher
- `net.zetetic:sqlcipher-android` from Maven Central (Community), checksum-verified by Gradle dependency verification.
- **FTS5 check at runtime** on first launch (S-02): open a temp table with `fts5`, and if it fails, set `search_mode=LIKE_FALLBACK` and surface a diagnostic — the app must not crash, and the degradation must be visible.

---

## 3. Gradle configuration essentials

```kotlin
android {
  compileSdk = 36
  defaultConfig {
    minSdk = 31
    targetSdk = 36
    ndk { abiFilters += listOf("arm64-v8a") }   // dev adds x86_64
  }
  buildFeatures { compose = true; buildConfig = true }
  packaging { jniLibs { useLegacyPackaging = false } }   // uncompressed .so, faster load
  dependenciesInfo { includeInApk = false; includeInBundle = false }  // no dependency metadata leakage
  androidResources { generateLocaleConfig = true }        // fa, en
}
```
- **R8 full mode** with `-dontwarn` only where justified; keep rules reviewed (TDLib's generated classes need one; JNI method names must be kept).
- **No `fallbackToDestructiveMigration`** — a lint/compile-time check fails the build if the symbol appears in release source.
- **Baseline profile** generated from the key journeys (cold start, chat open, search) and shipped in `assets/dexopt/`.

---

## 4. Manifest policy (release)

| Attribute | Value | Reason |
|---|---|---|
| `allowBackup` | `false` | T-09 |
| `dataExtractionRules` | exclude DB, tdlib, blobs, models | D2D/cloud |
| `usesCleartextTraffic` | `false` | no plaintext HTTP ever |
| `networkSecurityConfig` | system CAs only, no user CAs | blocks MITM proxies |
| `exported` | `false` for every component except the launcher activity | attack surface |
| `foregroundServiceType` | `microphone`, `dataSync` declared on the right services | platform requirement |
| `requestLegacyExternalStorage` | absent | scoped storage |
| permissions | `INTERNET`, `RECORD_AUDIO`, `POST_NOTIFICATIONS` (API 33+ guard), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`/`DATA_SYNC` (API 34+ guard), `USE_BIOMETRIC` | nothing else — no contacts, no SMS, no location, no camera, no storage |

**Note on `INTERNET`:** required by TDLib. The claim is not "no network permission" but "one network module, guarded by policy and tests" (`THREAT_MODEL.md` T-10).

---

## 5. CI pipeline (in order, all gates blocking)

```
1  lint-deps         licence allowlist + Gradle verification-metadata
2  build-native      llama.cpp, TDLib (docker), sherpa AAR fetch+hash, checksums
3  assemble-release  R8, ABI split, size report (fails > 120 MB)
4  unit-tests        core-domain, memory, agent, ranking, grammar (JVM, fast)
5  security-static   no Log in release dex · no fallbackToDestructiveMigration · no AGPL in graph
                     no HttpURLConnection outside :sync-telegram · no dynamic class loading
6  instrumentation   API 31 device + API 35 emulator: DB, crypto, agent, audit
7  migration-tests   previous-schema fixtures → migrate → invariant asserts
8  perf-gate         bench harness on the Pura 70: tok/s, RSS, search p95, cold start
9  sbom+sign         CycloneDX SBOM, APK signature (v2/v3/v4), sha256 published
```

Gates 1, 4, 5, 6 run on every PR; 8 runs on a self-hosted device runner (or a manual "device gate" checklist until one exists).

---

## 6. Signing and distribution

- **Keys:** release keystore generated offline, stored outside the repo, backed up in two physical locations; the APK is signed v2+v3 (v4 optional).
- **Versioning:** `versionCode = major*10000 + minor*100 + patch`; `versionName` semver. Model registry and DB schema versions are independent and recorded in the export header.
- **Distribution:** direct APK (sideload) is primary. AppGallery is possible but requires HMS-free packaging review; Google Play is irrelevant (no GMS on target).
- **Update path:** no in-app updater in v1 (no network beyond Telegram/downloader, no auto-check). The release page publishes APK + SBOM + sha256 + changelog; the user installs over the previous version (same signing key ⇒ data preserved).
- **Rollback:** not supported in-place (forward-only migrations). The README states: export before upgrading major versions. A "downgrade-safe" export is the supported path.

---

## 7. Reproducibility

| Artefact | Reproducible? | Method |
|---|---|---|
| Kotlin/Java build | Yes (mostly) | pinned Gradle/AGP/Kotlin, dependency verification, `SOURCE_DATE_EPOCH` |
| llama.cpp | Yes (same toolchain) | pinned commit + NDK version + CMake flags |
| TDLib | Yes | Docker image pinned by digest, build args recorded |
| sherpa-onnx AAR | Yes (upstream provides a reproducible-build guide `[V]`) | follow its pinning/NDK-strip guidance |
| APP overall | Bit-identical not guaranteed (R8 ordering, resource IDs) | "reproducible enough": two builds differ only in known non-deterministic fields, diff report stored |

---

## 8. Release checklist (manual, per version)

1. All ADR-affected features verified on the **physical Pura 70** (API 31), plus an API 35 emulator.
2. Perf gate green; budget table in `PRODUCT_SPEC.md` §5 updated with measured numbers.
3. `KNOWN_LIMITATIONS.md` updated for anything newly discovered.
4. Model registry manifest re-signed; every listed model's licence file present in `assets/licenses/`.
5. Export → wipe → import round-trip on a scratch install (proves data portability).
6. Security acceptance criteria (`THREAT_MODEL.md` §7) all green.
7. SBOM + sha256 + changelog published; upgrade notes written.

# DEPENDENCIES

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Rule:** every dependency below is either (a) verified in Stage 1 with a licence check, or (b) explicitly marked as *to be pinned at build time*. "Latest version" strings are deliberately absent — versions are pinned in `gradle/libs.versions.toml` and recorded with hashes at the first build.

---

## 1. Runtime dependencies (ship path)

### 1.1 Native / engines

| Dependency | Role | Licence | Verified state | Notes / risk |
|---|---|---|---|---|
| **llama.cpp** (`ggml-org/llama.cpp`) | LLM inference, GBNF, function-calling templates | **MIT** `[V]` | active, `v1.1.1` (2026-12-04); Android demo verified | pin commit/tag; build with `GGML_OPENMP`, `GGML_CPU_KLEIDIAI` on arm64; **arm64-v8a + x86_64 only** in the official demo CMake `[V]` |
| **sherpa-onnx** (`k2-fsa/sherpa-onnx`) | ASR, VAD, diarization, speaker embeddings, (optional) wake word | **Apache-2.0** `[V]` | `v2.0.4` (2026-12-09); AAR recipe + 17 Android demos verified | prebuilt AAR per ABI; verify it is built from the pinned tag; ONNX Runtime bundled inside |
| **Silero VAD** model (`silero_vad.onnx`) | VAD (alternative to sherpa's binding) | **MIT** `[V]` | models in-repo `[V]` | use only if we bypass sherpa's VAD |
| **TDLib** (`tdlib/td`) | Telegram client | **BSL-1.0** `[V]` | no releases → pin commit; Android build scripts verified | **we build it**; OpenSSL version decision at build time; interface = Java/JNI |
| **SQLCipher for Android** (`net.zetetic:sqlcipher-android`) | page-level DB encryption | **BSD-3** `[V]` | 4.21.0 documented, API 23+, 4 ABIs `[V]`; `SupportOpenHelperFactory` present `[V]` | **FTS5 availability must be verified** (S-02) |
| **Tink** (`tink-crypto/tink-java` → Android artifacts) | AEAD blob encryption, Ed25519 manifest | **Apache-2.0** `[V]` | active | use `tink-android`, not the JVM build |
| **ONNX Runtime (mobile)** | embedder execution | **MIT** `[V]` | arrives via sherpa-onnx and/or `onnxruntime-android` | avoid two ORT copies in the APK (S-01) |
| **hnswlib** | vector index (JNI) | **Apache-2.0** `[V]` | header-only C++ `[V]` | we write the JNI shim; ~1–2 kLOC C++ |

### 1.2 AndroidX / platform

| Dependency | Role | Licence | Notes |
|---|---|---|---|
| **Compose** (BOM), Material 3 | UI | Apache-2.0 | no GMS dependency |
| **Room 3** (`androidx.room3`) | persistence | Apache-2.0 | module renamed in androidx tree `[V]`; **SQLCipher compatibility is S-02** |
| **WorkManager** (`androidx.work`) | deferred jobs | Apache-2.0 | JobScheduler-based; works without GMS `[D]` |
| **Lifecycle / ViewModel / Navigation-Compose** | app structure | Apache-2.0 | |
| **DataStore** (preferences) | non-secret settings | Apache-2.0 | **never** for keys or personal data |
| **Biometric** (`androidx.biometric`) | unlock gate | Apache-2.0 | falls back to device credential |
| **Paging 3** | lists | Apache-2.0 | |
| **Baseline Profile / Macrobenchmark** | perf gates | Apache-2.0 | test-only |
| **Kotlin stdlib / coroutines / serialization** | language runtime | Apache-2.0 | kotlinx-serialization for JSON, no reflection-heavy stacks |

### 1.3 Explicitly rejected (and why)

| Rejected | Reason |
|---|---|
| `androidx.security:security-crypto` (EncryptedSharedPreferences) | deprecated upstream `[D]`; we own the key hierarchy |
| Firebase / Crashlytics / Analytics | violates no-telemetry; also unusable without GMS |
| OkHttp/Retrofit in the app core | only the downloader needs HTTP; keep the surface minimal (a tiny downloader over `HttpURLConnection`) |
| ObjectBox | closed native core (bindings only in repo `[V]`) + adds a second storage engine |
| USearch Java SDK | **requires Java 25 FFM API — not available on ART** `[V]`; would need custom JNI anyway |
| sqlite-vec (as default) | Android build unverified `[X]`; kept as S-02 challenger |
| Kuzu / Cozo | archived / gone `[V]` |
| mem0 / Letta / LlamaIndex / LangChain | Python/TS server runtimes; no Android path `[V]` |
| Screenpipe | commercial licence, desktop-only `[V]` |
| AGPL apps (RikkaHub, ChatterUI, Signal-Android, libsignal) | copyleft contamination; **reference only** |
| LiteRT-LM | not rejected — held as the ADR-0002 challenger until S-03 |

---

## 2. Model dependencies (weights are separate from code licences)

| Role | Candidate class | Licence status |
|---|---|---|
| Chat (3B–4B, GGUF Q4_K_M) | Qwen-family / Llama-family / Gemma-family instruct | **`[X]` UNVERIFIED** — Hugging Face unreachable in the research sandbox; must be checked per model before it becomes a default ([`KNOWN_LIMITATIONS.md`](../KNOWN_LIMITATIONS.md) L-06) |
| Embedding (384-d) | small sentence transformer (ONNX) or static embeddings | model-dependent; `model2vec` is **MIT** `[V]` |
| ASR | sherpa-onnx-compatible zipformer/paraformer (per language) | model-dependent `[X]` (sherpa-onnx code is Apache-2.0; models vary) |
| VAD | Silero | **MIT** `[V]` |
| Diarization | segmentation + speaker-embedding models compatible with sherpa-onnx | `[X]` |
| Speaker embedding | as above | `[X]` |

**Policy:** the signed manifest may only reference models whose licence text is bundled with the app (`assets/licenses/`), and the licence is shown before download.

---

## 3. Build-time tools

| Tool | Version policy | Notes |
|---|---|---|
| AGP + Gradle | pinned; **verified against SDK 36 support** | Kotlin 2.x with Compose compiler plugin |
| NDK | r27+ (CMake 3.22.1 minimum for TDLib; llama.cpp demo uses 3.31.6 → use ≥ 3.22.1 and test) | two different declared minimums is a known friction point (S-01) |
| CMake | 3.31.x if supported by AGP/NDK combo | |
| KSP | matches Kotlin | Room 3 compiler |
| TDLib build toolchain | Docker image pinned by digest | reproducible native build |

---

## 4. Licence allowlist (CI-enforced)

Allowed: `MIT`, `Apache-2.0`, `BSD-2-Clause`, `BSD-3-Clause`, `BSL-1.0`, `MPL-2.0` (file-level), `Zlib`, `ISC`, `Unicode-3.0`.
**Blocked:** `GPL-*`, `AGPL-*`, `SSPL`, `BUSL`, `Commons-Clause`, `NOASSERTION` (must be manually resolved), any "custom commercial" licence (Screenpipe).
Enforcement: `licensee`/`allowedLicenses` check in CI over the resolved dependency graph **and** over vendored native source.

---

## 5. Supply-chain controls

1. **Gradle dependency verification** (`gradle/verification-metadata.xml`) with checksums — required, so a swapped artefact fails the build.
2. **Native artefacts hashed** in `docs/BUILD_AND_RELEASE.md` and asserted in CI (`sha256sum -c`).
3. **SBOM** (CycloneDX) generated per release, published with the APK.
4. **No dynamic code loading**: no `DexClassLoader`, no plugin APKs, no remote scripts. Enforced by lint + review.
5. **Model manifest signature** verified at startup; a failed signature disables downloads entirely (does not disable existing local models).
6. **Renovate/dependabot-style updates are manual** for native components (llama.cpp, sherpa-onnx, TDLib) because each bump needs a device test; libraries may auto-PR with CI only.

---

## 6. Size budget per dependency (arm64, release, minified)

| Item | Estimate | Notes |
|---|---|---|
| llama.cpp (`libllama`, `libggml*`) | ~18–28 MB | CPU only, no CUDA/Vulkan backends |
| sherpa-onnx + ORT | ~35–50 MB | ORT dominates; `onnxruntime-mobile` build if compatible |
| TDLib + OpenSSL (static) | ~12–18 MB | 1.1.1 static is smaller `[D]` |
| SQLCipher | ~3 MB | |
| hnswlib JNI | <1 MB | |
| Kotlin/Compose/DEX resources | ~15–25 MB | R8 full mode |
| **APK total** | **90–125 MB** | within the 120 MB target but close → **S-01 must measure**, and ABI splits are mandatory |

**Consequence if the budget breaks:** ship `arm64-v8a` only (the device is arm64), which is already the plan; the emulator ABI stays in a debug-only flavour.

---

## 7. Export archive format (`.karin`)

```
[8 bytes  magic "KARIN1\0\0"]
[4 bytes  header length, LE]
[N bytes  header JSON: {format, schemaVersion, appVersion, createdAt, kdf:{alg,params,salt},
                        modelIds:[...], tables:[...], counts:{...}}]
[stream]  Tink AES-256-GCM-HKDF streaming ciphertext of NDJSON records:
          {"t":"message","v":{...}}\n{"t":"memory_item","v":{...}}\n...
```
- Encrypted by default with a user passphrase (Argon2id).
- The header is **not** encrypted (needed before key derivation) and therefore contains no personal data — only counts and versions.
- Import is idempotent by `content_hash`/ULID; a report is produced (added/skipped/conflicted).

---

## 8. Open dependency questions (blocking items tracked in `DECISIONS.md`)

| ID | Question | Blocks |
|---|---|---|
| D-030 | Does `sqlcipher-android` ship **FTS5**? | search design (fallback = LIKE) |
| D-031 | Room 3 + `SupportOpenHelperFactory` compatibility (driver API changes?) | data layer |
| D-032 | Does the pinned llama.cpp pass with `minSdk 31` and NDK r27 (demo uses 33)? | runtime |
| D-033 | Kirin 9010 dotprod/i8mm support → KleidiAI path usable? | perf target |
| D-034 | Which embedding model, and is its licence shippable? | retrieval quality |
| D-035 | TDLib local-DB cipher/mode + key semantics | encryption claim |
| D-036 | Argon2id library permissively licensed and safe on API 31? | export/high-security mode |

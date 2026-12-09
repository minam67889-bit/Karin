# AI_RUNTIME

**Status:** Stage 2 baseline · **Date:** 2026-12-09
**Scope:** llama.cpp integration, model lifecycle, download/verification, scheduling, memory/thermal control, constrained decoding, embedding runtime.
**Related:** `SYSTEM_ARCHITECTURE.md` §4/§9, `MODULE_BOUNDARIES.md` §3.1/3.3, ADR-0002, ADR-0011.

---

## 1. Baseline (fixed decision, with two caveats)

| Item | Decision | Evidence / caveat |
|---|---|---|
| Engine | **llama.cpp** (MIT) via JNI, `llama.h` C API | Verified Android example with `InferenceEngine`/`AiChat` facade and token `Flow` (`docs/android.md`) `[V]` |
| Model format | **GGUF**, 3B–4B class, Q4_K_M default | fixed product decision |
| ABIs | `arm64-v8a` (+ `x86_64` for emulator) | llama.cpp demo CMake **fails for other ABIs** `[V]` |
| minSdk | 31 | device is API 31 `[V]`; demo's `minSdk 33` must be lowered and re-verified (**S-03**) |
| CPU features | ARM NEON baseline; **KleidiAI/dotprod/i8mm paths unverified on Kirin 9010** | `[X]` — spike S-03 measures both paths |
| GPU/NPU | **not used in v1** | llama.cpp Android path is CPU-first; Huawei GPU/NPU access is not exposed to third-party apps in a supported way `[A]` |

**Caveat 1 — the runtime is challenged by LiteRT-LM.** ADR-0002 sets a bake-off gate (S-03). The seam exists (`LlmEngine`) so the loser is deleted, not worked around.
**Caveat 2 — 4B on 12 GB is a real but tight fit.** Budget: weights ~2.4 GB + KV ~250 MB @4k + runtime ~150 MB ≈ 2.8 GB peak, inside the 3.0 GB ceiling but leaving little room — hence the strict single-session rule and the 3B default.

---

## 2. Engine lifecycle

```
                 ┌──────────────┐  load()   ┌──────────────┐
  no model ─────▶│  UNLOADED    │──────────▶│   LOADING    │
                 │ (0 MB RSS)   │◀──────────│ (transient)  │
                 └──────────────┘  unload() └──────┬───────┘
                        ▲                          │ ok
                        │ idle timeout / LMK       ▼
                 ┌──────┴───────┐  release  ┌──────────────┐
                 │   DRAINING   │◀──────────│     READY    │
                 │ (abort inflight)         │ lease held   │
                 └──────────────┘           └──────────────┘
```

**Rules**
1. **Singleton.** Exactly one `EngineSession` per process; enforced by a `Mutex` inside `:engine-llm` and asserted in tests.
2. **Lease with modes.** `INTERACTIVE` (chat, 4 threads, full priority) and `BATCH` (extraction, 2 threads, `THREAD_PRIORITY_BACKGROUND`). A batch lease must yield within 90 s of an interactive request: the current token stream is aborted via the `abort_callback`, the job is re-queued, not failed.
3. **Idle unload.** After **180 s** without a stream in interactive mode, or immediately on `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL)`, the engine unloads. Reload cost is 1–3 s and is hidden behind a "thinking" state.
4. **Never at boot.** No warm-up on `Application.onCreate` (battery, and it makes cold start look broken).
5. **Never concurrent with recording.** The mic pipeline and the LLM cannot both own large memory simultaneously; the scheduler defers batch LLM work while a recording session is active.
6. **Crash isolation.** Native crashes (SIGSEGV inside ggml) are caught by a crash-recovery path: journal marks the job `FAILED(NATIVE_CRASH)`, the engine reloads once, and a second crash in the same session disables LLM features until app restart (never a boot loop).

---

## 3. Prompt assembly

```
system   : role + safety + output contract   (Karin-authored, never from data)
core     : core memory block (≤200 tokens)   (user-editable facts)
context  : <data> blocks with ids            (retrieved, untrusted)
history  : last N turns (summarised if long)
tool     : tool schemas rendered by chat template (llama.cpp native handlers)
user     : the request
```

- Templates: llama.cpp's `common/chat.h`-equivalent logic is **reimplemented minimally** in Kotlin (`TemplateRenderer`) so we control escaping and do not vendor `common/`. Supported: Llama-3.x, Qwen2.5/3, Gemma, Mistral-Nemo, Hermes-style. Unknown template ⇒ generic `Tool→JSON` envelope + a warning in diagnostics.
- Token accounting: `countTokens` before sending; if over budget, drop context blocks from lowest score upward *before* truncating history.
- **Every prompt is reproducible:** `prompt_version`, `template_id`, `model_id`, and a hash of the final rendered prompt are stored alongside the assistant message (local only).

---

## 4. Constrained decoding (the reliability lever)

| Use | Constraint | Why |
|---|---|---|
| Tool calls | GBNF grammar generated from the JSON Schema of the tool registry | Removes the "model wrote prose instead of JSON" class of failure entirely |
| Memory extraction | GBNF over the extraction schema (§`MEMORY_ENGINE.md` 3.2) | Same, plus enum closure for `kind` |
| Structured answers ("summarise as 5 bullets") | Optional per-feature grammar | Only where the UI depends on shape |

Grammar generation is a pure Kotlin component with unit tests (`SchemaToGbnf`) — it is small, testable, and the failure mode is visible in tests rather than in production. `llguidance` is available in llama.cpp and may replace GBNF if it proves faster on-device (**S-03** measures token overhead: grammar must cost < 8 % throughput).

**Anti-pattern explicitly rejected:** "ask nicely in the prompt for JSON". With a 3B model, that fails several percent of the time, and every failure is a user-visible broken feature.

---

## 5. Model registry, download and verification

### 5.1 Registry
The app ships a **signed manifest** (compiled-in `assets/models.json`, Ed25519-signed by the project key, verified at startup). Each entry:

```json
{
  "id": "qwen3-4b-instruct-q4km",
  "role": "CHAT",
  "display_name": "Qwen3 4B Instruct (Q4_K_M)",
  "params_b": 4.0, "quant": "Q4_K_M", "ctx_max": 8192,
  "size_bytes": 2490000000,
  "sha256": "…",
  "license_id": "Apache-2.0",
  "license_url": "…",
  "source": {"kind":"https","url":"…","mirrors":["…"]},
  "notes": "needs ≥8 GB RAM; 4k ctx recommended on 12 GB"
}
```

**No entry, no download.** A user-supplied GGUF is possible only via the "local file" path, which still requires an explicit hash confirmation and shows "unverified model" in the UI.

### 5.2 Download rules (ADR-0011)
1. **User-initiated only.** No background prefetch, no auto-update of models.
2. **Resumable** (`WorkManager` + HTTP `Range`), integrity-checked on completion, then re-verified on **every load** (size + SHA-256; full hash once per app version, cached in `model_registry.state='READY'` with mtime check).
3. **Licence shown before download**; acceptance stored in `consent_record(kind='MODEL_DOWNLOAD')` with the licence id.
4. **Storage layout:** `files/karin/models/<sha256>.gguf` — content-addressed, so a re-download of the same model is a no-op and a corrupted file is detectable by name/hash mismatch.
5. **Mirrors** are optional; if a mirror is used, the manifest hash still applies (no TOFU).
6. **No third-party file pickers** for model URLs — the URL comes from the signed manifest only.

### 5.3 Hardware-fit policy (prevents the "it doesn't work" review)
| RAM (reported by `ActivityManager.MemoryInfo.totalMem`) | Allowed chat models |
|---|---|
| ≥ 11 GB | 4B Q4 (4k ctx), 3B Q4 (8k ctx) |
| 8–11 GB | 3B Q4 (4k ctx) |
| < 8 GB | 1–2B Q4, warn about quality |
| Device reports low `availMem` at load time | refuse load, suggest smaller model |

Determined at runtime, not at install; thresholds configurable in the manifest so they can be tuned without a code release.

---

## 6. Performance control loop

A single `RuntimeGovernor` owns all knobs:

| Signal | Source | Action |
|---|---|---|
| Thermal status | `PowerManager.getCurrentThermalStatus()` | `MODERATE` → 3 threads; `SEVERE` → 2 threads + shorter max tokens; `CRITICAL` → stop batch jobs, refuse new BATCH leases |
| Battery level/charging | `BatteryManager` | BATCH jobs only when charging OR level > 40 % (configurable) |
| Foreground/background | process lifecycle | BATCH leases only in foreground service or WorkManager with a wakelock-free policy |
| Available memory | `onTrimMemory`, `availMem` | unload on `RUNNING_CRITICAL`; refuse 4B load below threshold |
| Measured tok/s | engine counters | if < 5 tok/s for 20 s → reduce `n_batch`, warn "device is throttling" |
| User in chat | UI signal | preempt BATCH (90 s grace) |

**All knobs are data, not code paths:** `RuntimePolicy` object, unit-tested, so a future device profile is a config change.

---

## 7. Embedding runtime

| Option | Dim | Footprint | Status |
|---|---|---|---|
| Small transformer (ONNX, ORT Mobile) | 384 | ~120 MB RSS | **default** (spike S-05 picks the model) |
| Static embeddings (`model2vec`-style, MIT) | 256–512 | ~20–40 MB | **guaranteed-cheap fallback** |
| llama.cpp embedding head | model-dependent | shares GGUF load | rejected as default: forces chat model resident, conflicts with the 1.6 GB pipeline budget |

- Vectors are **L2-normalised at write**, stored as float32 LE BLOB (ADR: no float16 unless storage forces it — precision loss hurts short-query retrieval).
- Embedding runs in a **separate ORT session** from ASR (different threads, different models) and never inside the LLM lease.
- `modelId`/`dim` are written into `index_meta`; any mismatch = `is_stale` = keyword-only search until `REINDEX`.

---

## 8. What we deliberately do not do

| Not doing | Reason |
|---|---|
| Speculative decoding / draft models on-device | needs a second model resident; budget is already tight (revisit after S-03 data) |
| Continuous batching / multi-session serving | one user, one conversation; adds complexity for no benefit |
| GPU/NPU offload to Huawei silicon | no supported public path for third-party LLM compute on HarmonyOS 4.x `[A]` |
| Fine-tuning / LoRA on device | thermal+battery prohibitive, and quality risk without evaluation data |
| Vision/multimodal in v1 | model size doubles for marginal personal-AI value |
| Model auto-updates | violates offline/no-network-by-default and breaks reproducibility of extraction versions |

---

## 9. Verification checklist for the runtime (S-03 exit criteria)

1. 3B Q4_K_M loads on Pura 70 in ≤ 4 s from cold page cache, ≤ 1.5 s warm.
2. Decode ≥ 8 tok/s sustained for 5 min without `SEVERE` thermal; ≤ 5 tok/s triggers a visible degradation notice.
3. Peak RSS of `karin` process measured at ≤ 2.4 GB with 3B/4k; ≤ 3.0 GB with 4B/4k.
4. Grammar-constrained tool call produces valid JSON in ≥ 98/100 attempts, with throughput cost < 8 %.
5. Kill -9 mid-stream: no leaked native memory across 10 cycles (RSS returns to baseline ±50 MB).
6. `minSdk 31` build runs on API 31 (device) and API 35 (emulator) with identical behaviour.
7. Corrupt/truncated GGUF: refused before `llama_load_model` (verify by hash), no crash.
8. LiteRT-LM comparison completed on the same prompts/models; ADR-0002 updated with numbers.

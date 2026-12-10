# Stage 3 — What the tested apps actually do (and what we take from each)

**Date:** 2026-12-09 · **Purpose:** the user's instruction was explicit — study projects that have
been through the same problems before writing our own UI, model handling and memory. This is that
study, with the licence of each project stated first because it decides what may be reused.

| Project | Licence | Platform | Verdict |
|---|---|---|---|
| [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) ★9.5k | **AGPL-3.0** | Kotlin/Compose | **Reference only** (copyleft). UX patterns studied. |
| [Vali-98/ChatterUI](https://github.com/Vali-98/ChatterUI) ★3.0k | **AGPL-3.0** | React Native | **Reference only.** Model-import UX studied. |
| [shubham0204/SmolChat-Android](https://github.com/shubham0204/SmolChat-Android) ★933 | **Apache-2.0** | Kotlin/Compose | **Technique source** — llama.cpp JNI pattern studied; our JNI is our own code against the pinned header, attributed in `ATTRIBUTIONS.md`. |
| [Mobile-Artificial-Intelligence/maid](https://github.com/Mobile-Artificial-Intelligence/maid) ★2.8k | **MIT** | Flutter | Reference; no code taken (different stack). |
| [mycelia-tech/mycelia](https://github.com/mycelia-tech/mycelia) ★34 | **MIT** | Deno + MongoDB + Redis | **Idea source** — self-hosted memory/timeline; runtime rejected on Android (already L-04/L-05 in Stage 1). |
| [smixs/iva-agent](https://github.com/smixs/iva-agent) ★318 | **MIT** | Node/Telegram | **Idea source** — the memory tree. Adopted as our card model (D-057). |
| [nbramia/LifeOS](https://github.com/nbramia/LifeOS) ★47 | **GPL-3.0** | Python | **Reference only** (copyleft). Ideas: restart-safe audit, per-conversation model choice. |

## 1. What each one taught us, concretely

### SmolChat-Android (Apache-2.0) — the llama.cpp JNI pattern
Read: `smollm/src/main/cpp/LLMInference.{h,cpp}`, `CMakeLists.txt`, `docs/update_llamacpp_submodule.md`.

- It pins llama.cpp as a **submodule** and builds it with `add_subdirectory` — same shape as our
  `scripts/fetch-native.sh` + CMake, which validates the approach.
- The generation loop is **one token per `llama_decode`**, sampling with `llama_sampler_sample`,
  and it distinguishes **prefill** time from generation time so tok/s is not polluted by the prompt
  pass. Adopted (our loop counts tokens only after prefill; the metric shown in the chat bubble is
  completion-only).
- It **buffers partial UTF-8** (`_cacheResponseTokens`, `_isValidUtf8`) and only emits complete
  sequences. This is the single most important detail for Persian text: a 2–3 byte code point split
  across token boundaries otherwise renders as ``. Adopted, with an explicit boundary scanner.
- It builds the chat prompt with llama.cpp's `common` chat-template helpers (Jinja). **Rejected for
  M1**: it drags the `common` library into the ABI and silently depends on GGUF template metadata.
  We use an explicit, user-visible template choice (D-054) instead — worse for exotic models,
  much easier to reason about and test.
- It also ships a `GGUFReader` and a Hugging Face model browser. Not adopted: our model is
  user-imported, because bundling or auto-downloading weights is a licence question we cannot
  answer yet (L-06).

### rikkahub (AGPL-3.0) — the product shape
- Material 3, per-conversation settings, a model picker per chat, prompt variables (model name,
  time), and a "file-based memory" feature. The last one is notable: a 9.5k-star app chose
  human-readable files over a graph database — the same direction as our cards (D-057).
- It is **provider-oriented** (OpenAI/Anthropic-compatible endpoints, search providers, MCP). That
  is exactly what we must not be: cloud-first. We keep only the local-first parts.

### ChatterUI (AGPL-3.0) — model import
- Two import modes: **"Import Model"** (copy into the app, faster startup) and **"Use External
  Model"** (load straight from the document picker, no copy). Both are worth having; M1 implements
  copy-only and records the external-fd mode as D-055, because it requires holding a
  `ParcelFileDescriptor` for the model's lifetime.
- It exposes the prompt format as a user choice and ships a character-card importer. We adopted the
  first (template per model), deferred the second.

### maid (MIT) — Flutter, so nothing portable, but the feature bar
Character chat, model management, TTS. TTS is a plausible M7+ addition; noted, not scheduled.

### mycelia (MIT) — the memory/timeline discipline
- **Prompt windows carry their boundary reason** (`initial`, `source_change`, `prompt_limit`,
  `segment_limit`, `adaptive_truncation`) and chunk rows are a state machine with retry counts and
  `retry_after`. Our `JobJournal` already has the state machine; the boundary-reason idea is
  adopted into provenance metadata (an extracted fact should say *why* it was cut where it was).
- Timeline at **multiple resolutions** (5 min → 1 week), with density precomputed and detailed
  intervals loaded lazily. Adopted as the shape of our future timeline (M4), not built yet.
- Its runtime (Deno + MongoDB + Redis + Docker) remains **rejected for Android** — same conclusion
  as Stage 1, now with the code in front of us.
- Its `verify`/`doctor` discipline matches our `scripts/check-invariants.sh` / `check-docs.py`.

### iva-agent (MIT) — the memory tree (the biggest single idea we took)
- **Leaves** = verbatim daily logs, never paraphrased on arrival. **Branches** = nightly rollups
  day → week → month → year, schema-validated. **Trunk** = one `CORE.md` (≤3,600 chars) that rides
  in **every** prompt, plus typed cards (contacts, projects, decisions, ideas, notes).
- Two rules adopted wholesale:
  1. **Raw first, derived second.** The transcript is the truth; extraction is a derived view that
     can be recomputed and must never overwrite the source.
  2. **A small, always-present core.** Our `ContextAssembler` already reserved 200 tokens for core
     lines; the UI now lets the user pin cards, with a ~1,200-character budget shown in the editor.
- Rejected: Telegram-as-input and the markdown-vault-as-filesystem (we need encryption, and files
  are not encrypted by default there).

### LifeOS (GPL-3.0) — ideas only
- Restart-safe audit of every tool call and model turn; budgets parsed from natural language and
  enforced **outside** the agent loop; "ask when genuinely stuck instead of guessing".
- Adopted as requirements in `AGENT_SECURITY.md` (already present) and the crash-safety tests
  (M8). No code: GPL-3.0 and we are not relicensing.

## 2. What this changed in Karin (this turn)

| Change | Reason | Where |
|---|---|---|
| Real llama.cpp inference loop (prefill, sampling, streaming, cancel, UTF-8 boundaries) | without it the app cannot chat | `engine-llm/src/main/cpp/jni_bridge.cpp` |
| Explicit chat template per model (ChatML / Llama-3 / plain) | SmolChat's Jinja path needs `common`; explicit is testable | D-054, `PromptComposer` |
| Copy-on-import GGUF, hashed, with per-model template + context | ChatterUI's "Import Model", no bundled weights | `ModelManager`, D-055 |
| Typed cards + "pin to prompt" core budget | IVA's trunk; makes the app useful with **no model** | `CardStore`, `MemoryScreen`, D-057 |
| Encrypted JSON documents for chats/cards/models | SQLCipher is still an unproven spike (KI-02); plaintext is not an option | D-053 |
| tok/s and token counts per reply | SmolChat's prefill/generation split; the user can judge the device | `ChatController` |

## 3. What we deliberately did **not** copy

- No AGPL or GPL code (rikkahub, ChatterUI, LifeOS) — patterns only.
- No model weights, no Hugging Face browser, no auto-download (licence risk, APK size, G-01).
- No cloud providers, search APIs, MCP, or character cards — they contradict the product.
- No Jinja template engine in the ABI for M1 (revisit only if real GGUFs fail with our templates).

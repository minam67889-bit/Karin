# ATTRIBUTIONS

Karin's own code is original. This file records the projects whose *technique* shaped it, because
"we read it and wrote our own" still deserves credit — and because two of them are copyleft, which
means nothing may be copied from them at all.

| Project | Licence | What we learned | Copied? |
|---|---|---|---|
| [shubham0204/SmolChat-Android](https://github.com/shubham0204/SmolChat-Android) | Apache-2.0 | llama.cpp JNI structure, prefill-vs-generation timing, partial-UTF-8 buffering before emitting tokens | **No code copied.** Our `jni_bridge.cpp` is written against the pinned `llama.h`; the UTF-8 scanner is our own implementation of a documented Unicode rule. |
| [smixs/iva-agent](https://github.com/smixs/iva-agent) | MIT | The memory tree: verbatim leaves, folded summaries, a small always-present CORE plus typed cards; "raw first, derived second" | **No code copied.** Card model and core budget are our design, described in D-057. |
| [mycelia-tech/mycelia](https://github.com/mycelia-tech/mycelia) | MIT | Prompt-window boundary reasons, chunk retry state machine, multi-resolution timeline | **No code copied** (different runtime entirely). |
| [Vali-98/ChatterUI](https://github.com/Vali-98/ChatterUI) | **AGPL-3.0** | The two model-import modes (copy vs external) | **Nothing copied, and nothing may be.** |
| [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) | **AGPL-3.0** | Material 3 layout conventions, per-conversation model choice, file-based memory | **Nothing copied, and nothing may be.** |
| [nbramia/LifeOS](https://github.com/nbramia/LifeOS) | **GPL-3.0** | Restart-safe audit, budgets enforced outside the agent loop | **Nothing copied.** |

Third-party libraries and their licences are inventoried in [`docs/DEPENDENCIES.md`](docs/DEPENDENCIES.md).

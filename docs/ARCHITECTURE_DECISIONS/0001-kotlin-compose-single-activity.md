# ADR-0001 — Kotlin + Compose, single-activity, no cross-platform shell

**Status:** Accepted · 2026-12-09 · **Deciders:** principal architect (Stage 2)

## Context
Fixed product decisions: Kotlin, Jetpack Compose. Stage 1 surveyed the Android LLM app landscape and found the deepest, permissively licensed Android references in Kotlin (`google-ai-edge/gallery`, Apache-2.0; `shubham0204/SmolChat-Android`, Apache-2.0), while the cross-platform shells (PocketPal/RN, ChatterUI/RN, qvac, Llamatik) all pay a native-bridge tax on exactly our hardest seams: audio capture, TDLib, keystore crypto, long-running services.

## Decision
Native Android app in Kotlin with Compose UI, one `Activity` hosting a Compose navigation graph, ViewModels per feature, manual DI. `minSdk 31`, `compileSdk`/`targetSdk` 36.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| React Native + `llama.rn` (MIT) | verified Android support, but adds a JS runtime for TDLib/audio/crypto interop; debugging native crashes through a bridge on a device without GMS is a poor trade |
| Flutter (`flutter_edge_ai`, `qvac`) | same bridge problem plus a second rendering stack; no verified TDLib story |
| Kotlin Multiplatform shell (Llamatik, MIT) | interesting, too young (248★) to bet the product on; KMP adds nothing for an Android-only v1 |
| Java + Views | no reason in 2026; Compose is the fixed decision |
| Multi-activity | back-stack and locked-state lifecycle handling is simpler with one activity + explicit nav |

## Consequences
- Direct access to NDK/JNI, `AudioRecord`, Keystore, foreground services without a bridge layer.
- Compose performance on a large multi-resolution timeline is unproven (`OPEN_QUESTIONS` Q10) — mitigated by using a canvas-based renderer for the timeline and testing early.
- No code sharing with a future iOS client; accepted, since iOS is out of scope.

## Verification
UI tests on API 31 device; Macrobenchmark cold start ≤ 2.5 s target.

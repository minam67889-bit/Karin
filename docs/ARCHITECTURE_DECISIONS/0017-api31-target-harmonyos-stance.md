# ADR-0017 — API 31 floor, API 36 compile/target, explicit HarmonyOS-NEXT stance

**Status:** Accepted · 2026-12-09

## Context
The named device is a **Huawei Pura 70**, which ships HarmonyOS 4.2 (China) / EMUI 14.2 (international). Verified: the AOSP base of HarmonyOS 4.2 is **Android 12 / API 31** (HarmonyOS version-history table plus independent device reports from HarmonyOS 4.2/4.3 devices), there is **no Google Play / GMS**, and HarmonyOS NEXT (5.x) **removes the AOSP layer so APKs do not install natively** (container routes exist but are unsupported by us).

## Decision
- `minSdk = 31`; `compileSdk = 36`; `targetSdk = 36` (keeps the app installable on newer AOSP devices and avoids legacy behaviour switches).
- **Every runtime API above 31 must be guarded** (`SDK_INT` checks); no dependency may require API 33+ in the hot path (this already forced attention on llama.cpp's demo `minSdk 33` — lowered and re-verified in S-03).
- Foreground-service types declared for both the API 31 model and the API 34+ model.
- The app **states** that it targets HarmonyOS 4.x/EMUI 14.x/Android 12+, and that upgrading to HarmonyOS NEXT will make the APK uninstallable/non-functional without a container.
- Post-notification permission (`POST_NOTIFICATIONS`) requested only on API 33+.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| `minSdk 33` (as in the llama.cpp demo) | would exclude the actual target device — the demo's default is a trap |
| `minSdk 26` for wider reach | no benefit for a single-device product; drags in compatibility shims and untested paths |
| `targetSdk` pinned low (31) to avoid restrictions | Play-style policy pressure, and it would accumulate behaviour debt; guards are cheaper |
| Building a HarmonyOS-native (ArkTS) variant | different platform, different language, out of scope and unrequested |
| Claiming HarmonyOS-NEXT support via DroiTong/EasyAbroad containers | unsupported runtime, background/services/keystore semantics unknown; would be a false promise |

## Consequences
- Some modern conveniences (predictive back, per-app language on older builds, FGS type enforcement) must be conditionally implemented or omitted.
- Testing must cover **two** API levels: the device (31) and a modern emulator (35/36).
- A future HarmonyOS-NEXT requirement would be a **new product** (ArkTS/native), not a port; this ADR is the fork in the road and must be re-read before any such commitment.

## Verification
Build + full instrumentation on both API 31 device and API 35/36 emulator, every release.

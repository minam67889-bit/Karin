# ADR-0003 — Single process, no IPC services

**Status:** Accepted · 2026-12-09

## Context
Four native libraries (llama.cpp, sherpa-onnx/ORT, TDLib, SQLCipher) plus Keystore-backed keys. Android allows `:process` splitting, commonly used to isolate crash-prone natives.

## Decision
One application process. Background work runs in foreground services / WorkManager **inside** the same process. No `AIDL`, no bound services, no `ContentProvider` for internal data.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| Separate `:llm` process | doubles the `.so` mapping and page cache; forces serialisation of every token through IPC; 12 GB is enough for one process, and the LMK would rather kill one big process than protect two |
| Separate `:telegram` process | TDLib crashes are rare but real; a watchdog/restart in-process plus journaled jobs is sufficient, and cross-process key access would weaken the Keystore boundary |
| `:remote` for crypto | moves keys across a boundary for no threat-model gain (same UID) |

## Consequences
- Native crash in any engine kills the whole app: mitigated by crash-loop detection, journaled jobs, `FAILED(NATIVE_CRASH)` states and a "disable feature until restart" policy.
- Memory is managed globally: the `RuntimeGovernor` (single owner of thread counts, model residency) is possible precisely because everything is in one process.
- No IPC attack surface; components are all `exported=false`.

## Verification
Resilience tests (`TEST_STRATEGY.md` §6) including native crash injection in the fake engine.

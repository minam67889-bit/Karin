# ADR-0010 — Agent = proposal + capability gate + confirmation; no remote skills

**Status:** Accepted · 2026-12-09

## Context
Ingested content is attacker-influenced (anyone can message the user). A 3B model will eventually follow an injected instruction at the text level. Stage 1 found one strong enforcement pattern (Screenpipe: per-consumer capability gating enforced outside the model, at three layers) and one anti-pattern (Google AI Edge Gallery's "Agent Skills loaded from a URL").

## Decision
The model **proposes**; `ToolExecutor` **decides**. Tools are a closed, compiled-in set (8 in v1, one of them disabled by default). Every call passes: strict schema validation (grammar-constrained output) → semantic validation → capability grant check (scope, expiry, per-chat) → confirmation for MUTATING/EGRESS/DESTRUCTIVE → execution → immutable audit row. No dynamic tool loading, no remote manifests, no plugins. `UntrustedText` makes content→instruction splicing a type error.

## Alternatives considered
| Alternative | Why rejected |
|---|---|
| MCP server inside the app | widens the local attack surface (any local client could call tools) for a feature nobody asked for; revisit only with authenticated transport |
| LangChain4j / Semantic Kernel | JVM-server assumptions, reflection-heavy, no Android verification `[X]` |
| "Trust the model, gate in the prompt" | the failure mode is a user-visible data leak; prompts are not a security boundary |
| Gallery-style remote skills | remote tool definitions = remote influence channel; rejected outright |
| No agent at all | loses the product's utility; the capability model makes agency safe enough |

## Consequences
- Fewer, dumber tools; the assistant can do less, but nothing it does is unauthorised.
- Confirmation UX becomes a first-class product surface (it *is* the safety model, not a dialog).
- Audit table grows; it is the accountability feature users will ask for.

## Verification
`AGENT_SECURITY.md` §10 red-team suite as a release gate.

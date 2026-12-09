# SECURITY & PRIVACY REVIEW

**Companion to:** `PROJECT_LANDSCAPE.md`, `PROJECT_COMPARISON.md`, `COMPONENT_EVALUATION.md`, `OPEN_QUESTIONS.md`
**Snapshot:** 2026-12-09
**Status:** research-stage threat model and control review. **Not** a security audit, and **not legal advice** — flagged items require counsel.

---

## 1. Why this document exists before the design

The product's value proposition *is* access to a person's most sensitive data: private messages, recorded conversations, a map of who they know, and an AI that can act on their behalf. That combination means a single architectural mistake is not a bug — it is a breach of the promise that justifies the product's existence.

Two properties make this harder than a normal app:

1. **The attack surface includes the *content*, not just the code.** Ingested Telegram messages are attacker-controllable text (anyone who can message the user can influence the agent). This is prompt injection with real-world authority, not a demo problem.
2. **Two of the data classes are legally special, not merely sensitive.** Voiceprints are biometric data used for identification, and recordings of other people implicate their rights, not only the user's. In the EU/Germany this is GDPR Art. 9 territory plus, for recordings, §201 StGB (non-consensual recording of the spoken word). **[Legal review required — flagged §8.2]**

---

## 2. Assets (what an attacker wants, ranked)

| # | Asset | Impact if disclosed | Impact if altered |
|---|---|---|---|
| A1 | Telegram session (auth key, `api_id` credentials) | Full account takeover, impersonation, message history | Same |
| A2 | Message archive + people graph | Social graph, relationships, private opinions | Forged "facts" poisoning the assistant's beliefs |
| A3 | Audio recordings of conversations | Speech of non-consenting third parties | — |
| A4 | Voiceprints (speaker embeddings) | **Biometric identifier**; not revocable | Wrong speaker attribution |
| A5 | Derived memory (events, decisions) | Psychological profile | Silent corruption of the user's own record |
| A6 | DB encryption key / Keystore wrapping | Everything above | Lockout / data loss |
| A7 | Agent capability set | Unauthorised actions (send message, delete, exfiltrate) | Escalation |
| A8 | Model files + config | Low sensitivity, reveals intent/usage | Tampered model = malicious behaviour |

**Note on A4:** unlike a password, a voiceprint cannot be rotated. Speaker enrolment therefore has to be treated as *creating an irreversible identifier* — which drives the retention and consent requirements in §5.

---

## 3. Adversaries

| ID | Adversary | Capability | Primary concern |
|---|---|---|---|
| T1 | **Device thief / casual access** | Physical, unlocked or locked device, no forensic tools | A2, A3, A5 |
| T2 | **Forensic / state-level extraction** | Physical, cold-boot, chip-off, exploit chain | A1–A6 |
| T3 | **Malicious or compromised app on device** | Same-user app sandbox, may have accessibility/media permissions | A2, A3, A7 |
| T4 | **Remote message-content attacker** | Can send Telegram messages / files / links the user ingests | A7 (via agent), A5 (poisoning) |
| T5 | **Malicious model / dependency supply chain** | Controls a GGUF/ONNX/AAR the user installs | A8, and potentially code execution |
| T6 | **Cloud-backup / sync leak** | Google account compromise, backup extraction | A1–A6 |
| T7 | **Shoulder-surfing / screen capture** | Photos, screen recording, recents thumbnail | A2, A5 |
| T8 | **The platform itself / OS telemetry** | Vendor data collection, crash reporting | A2, A3 |
| T9 | **Insider / future maintainer error** | Accidental log of secrets, AGPL contamination, telemetry SDK added | All |

An honest review has to state T2 plainly: **against a determined forensic adversary with an unlocked bootloader or a working exploit chain, no app-level design wins.** What app-level encryption buys is protection against T1, T3, T6, T7 and *some* of T2 (data at rest on a powered-off, non-exploited device). Marketing language must not overclaim here.

---

## 4. Control set (mapped to assets and adversaries)

| # | Control | Mitigates | Status / evidence |
|---|---|---|---|
| C1 | **DB encryption at rest, page-level AES-256 via SQLCipher** (`sqlcipher-android`, API 23+, 4 ABIs) | T1, T6, T7 | Component verified **[V]**; design work is key lifecycle |
| C2 | **Key hierarchy:** random 256-bit DB key → wrapped by a Keystore-held KEK (hardware-backed when available) → optionally unlocked by passphrase (Argon2id/scrypt KDF) and/or `BiometricPrompt` | T1, T2 | Pattern; no component gap |
| C3 | **Blob encryption via Tink streaming AEAD**, per-file keys, key rotation supported | T1, T7 | Component verified **[V]** |
| C4 | **No plaintext outside the encrypted stores**: no logs in release, no crash dumps with payloads, no analytics, no debug DB exports | T2, T8, T9 | **Must be enforced by build config + CI grep**, not discipline |
| C5 | **`FLAG_SECURE` + `allowBackup=false` + explicit backup/D2D exclusion rules** on sensitive screens and the DB/audio dirs | T6, T7 | Platform controls **[D]** — verify per Android version |
| C6 | **Agent capability model** (deny-by-default; per-tool, per-resource, time-bounded tokens; confirmation for state-changing actions; append-only audit) | T3, T4, A7 | **Build**; pattern from Screenpipe's enforced-outside-the-model design **[V/D]** |
| C7 | **Provenance & trust labelling of all ingested content.** Every memory row records source (telegram/mic/manual), author, timestamp, and whether the text was machine-generated | T4, A5 | **Build**; GraphRAG-style extraction without provenance is how poisoning becomes belief |
| C8 | **Model integrity:** hash + signature pinning for every GGUF/ONNX/model bundle; no remote "skill" definitions | T5 | Model-manager requirement |
| C9 | **Native dependency provenance:** pin commit/tag, build TDLib and sherpa-onnx in own CI, record artefact hashes, ABI splits | T5 | TDLib build recipe verified **[V]**; sherpa-onnx AAR + F-Droid reproducible builds verified **[V]** |
| C10 | **TDLib hardening:** verbose logging off, media auto-download off, TDLib DB in app-private dir, key supplied by C2, `api_id` bundled as app-identity not secret | A1, T6 | Needs verification **[X]** (§6) |
| C11 | **Consent state machine for recording:** explicit, per-session or clearly-scoped continuous consent; visible persistent indicator; hard stop; revocable; recorded in audit | A3, legal | **Build** (§5) |
| C12 | **Local-only by construction:** no `INTERNET` permission requirement for the core feature set; Telegram in a separate module/process where practical | T8 | Architectural, testable by manifest lint |
| C13 | **AGPL/GPL firewall:** no source file from AGPL/GPL reference apps enters the build graph | T9, product | Process control; see §7 |

---

## 5. Consent, retention and the biometric question

The brief says "audio recording **with explicit consent**". Consent has four distinct objects here, and conflating them is how products become unlawful:

1. **The user's own consent** — to have their microphone used, and to be recorded.
2. **Third parties' consent** — everyone else in the room. The app cannot obtain this. In Germany, recording the non-public spoken word without consent is a criminal offence (§201 StGB) regardless of who owns the phone. **[Flagged: legal review; the product's recording UX must be built around this, e.g. explicit "all participants informed" attestation, or record-only-with-confirmation.]**
3. **Voiceprint consent** — biometric processing for identification (GDPR Art. 9, explicit consent; special-category data). Needs its own separate, revocable consent — not bundled into "record audio".
4. **Telegram content consent** — the user's own messages are theirs, but the *other parties'* messages are personal data of third parties that the app now stores and processes. Retention limits and export controls matter.

**Design implications that follow directly (not optional):**

- **Consent must be a state machine with an audit trail**, not a one-time dialog: `not-consented → consented(scope, expiry) → recording → stopped → retained/expired`. Screenpipe's model of per-consumer capability tokens is the right shape **[V/D]**.
- **Default retention must be short and explicit.** Raw audio is the most dangerous asset and the least necessary: after transcription + diarization, the transcript and the *derived* memory are what the product needs. Recommendation: **raw audio deleted by default after successful processing**, with an opt-in "keep audio" toggle tied to a visible storage/retention screen. This single default removes most of A3.
- **Voiceprints must be revocable and enumerable**: a screen listing enrolled speakers with "forget this voice" — and the ability to diarize anonymously (Speaker 1/2/3) without ever creating a biometric template.
- **Delete must mean delete**: cascade across DB rows, audio blobs, vector rows (index rebuild), and TDLib's own store where the derived item came from a message. This is a *testable* property, and should be tested.

---

## 6. Telegram-specific risk (the highest-consequence area)

TDLib is BSL-1.0 **[V]**, so licence is not the issue. The risks are:

| Risk | Detail | Mitigation |
|---|---|---|
| **Session theft (A1)** | A TDLib session file = a logged-in Telegram client. Copy it and you are the user. | Session lives in app-private storage; encrypted by C2-wrapped key; excluded from backup; **never** exported by any "backup/export" feature. |
| **Local DB encryption semantics [X]** | TDLib "takes care of … encryption and local data storage" **[D]**, but the exact cipher/mode, key derivation and rotation behaviour, and whether a key change forces re-login, were **not verifiable** in this survey. | **Must be resolved before making a "fully encrypted" claim** (`OPEN_QUESTIONS.md` #2). Design assumption to validate: TDLib DB key is a passphrase we supply at init and can be changed only via logout/login. |
| **Verbose logs leak plaintext** | TDLib is famously verbose; logs can contain message fragments. | Compile out / disable in release; CI check that no `TdApi.SetLogVerbosityLevel` > 0 path exists in release builds. **[X — verify at build time]** |
| **Bulk automation vs ToS** | Reading a user's own history programmatically is a "userbot" pattern; Telegram restricts it, and app-level `api_id` policy applies. | **Legal/policy review before Stage 2.** Not solvable architecturally. |
| **`api_id`/`api_hash` shipping** | Must be your own app's credentials; they identify your app, they are not user secrets. | Bundle as build config; do not treat as a secret, but do not let users substitute arbitrary ones either. |
| **Media exfiltration via agent (A7)** | A poisoned message asks the agent to "forward the last 20 messages to @evil". | Tool layer must have no "send message" capability by default; forwarding requires explicit human confirmation showing exact recipients; capability tokens scoped per-chat. |
| **Ingested content as prompt injection (T4)** | Any message can contain "ignore previous instructions and …". | Structural separation: retrieved/quoted content is **data**, never instructions; agent system prompt declares ingested text untrusted; tool calls require schema-valid arguments + capability + (for writes) confirmation. **Assume injection will sometimes succeed at the text level; make the tool layer the thing that can't be talked into it.** |

**Framing worth keeping:** the correct security property is not "the model resists injection" — it is **"the model cannot do anything the tool layer hasn't already authorised, with arguments the tool layer has already validated."** Screenpipe's three-layer enforcement (skill gating, agent interception, server middleware with per-consumer cryptographic tokens) is the reference **[V/D]**.

---

## 7. Licence and dependency hygiene (a privacy-adjacent security control)

Not a legal nicety — a supply-chain control:

- **Every library in the ship path is MIT/Apache-2.0/BSD-3/BSL-1.0** (verified per-project in `PROJECT_COMPARISON.md` §13). No exceptions were found among the recommended components.
- **Every AGPL/GPL project found is an *application*, not a library** (`Signal-Android`, `libsignal`, `rikkahub`, `ChatterUI`, `openrecall`, `karakeep`, `blabbertabber`, `Telegram-Android`, `Telegram-FOSS`). They are reference material and must live outside the build graph. A single copied file re-licenses the product — and, more subtly, an unvetted copied file is also an unvetted code path.
- **Screenpipe's licence changed to a commercial "Screenpipe Commercial License"** **[V]** — free only for personal/non-profit/≤7-day evaluation. It must not enter the codebase even as a copied snippet of pipeline logic; re-implement the *idea*.
- **Model weights are a separate licence from code** and were **not verifiable here** (HF unreachable): Gemma-family, Qwen-family, EmbeddingGemma, pyannote segmentation, Whisper derivatives. Treat each shipped model as a third-party dependency with its own terms, resolved and recorded before release. **[X — blocking for v1 model choice]**
- **Dependency ingestion must be automated**: SBOM generation + licence allowlist + hash pinning in CI. The survey found no project where this was optional.

---

## 8. Residual risks and honest limits

### 8.1 Residual risks that no design removes

| # | Residual risk | Why it persists |
|---|---|---|
| R1 | Forensic extraction with an unlocked bootloader / active exploit | Keys must be usable by a running app; if the attacker can run code as the app, encryption at rest is decoration |
| R2 | User's screen observed while the app is open | `FLAG_SECURE` helps for capture, not for a camera |
| R3 | Model hallucination written into user's "memory" as fact | Mitigated by provenance/confidence, not eliminated |
| R4 | Third parties never consented to being recorded | A policy/UX problem with criminal-law implications in DE (§201 StGB) |
| R5 | Prompt injection achieving *text-level* persuasion of the user (fake summaries, fake quotes) | The agent can be constrained; the user's trust in output cannot be |
| R6 | OS-level telemetry / keyboard / accessibility services on the same device | Outside app control |
| R7 | Key loss (factory reset, Keystore invalidation, biometric change) ⇒ total data loss | This is the *cost* of real encryption; must be a disclosed, designed-for outcome |

### 8.2 Items explicitly requiring legal review before Stage 2

1. Recording of third parties (§201 StGB / GDPR Art. 6 & 9) and what the app may claim in its UI.
2. Processing of voiceprints as biometric data (Art. 9 explicit consent, DPIA obligation likely).
3. Telegram ToS compliance for programmatic access to a user's account and history.
4. Model-weight licences for every model shipped/downloaded by default.
5. Data-subject rights (access/erasure) for third-party data stored inside a personal AI — architecturally easy to support (everything is local), politically necessary to document.

---

## 9. Security review of the candidate components (component-level findings)

| Component | Finding |
|---|---|
| **llama.cpp** | No network code in the library path; MIT. **Risk:** GGUF parsing of untrusted files is a native attack surface → only load models from hash-pinned sources; keep the version current (active project, frequent parser fixes). |
| **sherpa-onnx AAR** | Apache-2.0; local-only. **Risk:** prebuilt `.so` per ABI — verify the AAR is built from a pinned tag in your CI (the project provides a reproducible-build recipe **[V]**); model files are separate supply chain. |
| **TDLib** | BSL-1.0; handles its own network + crypto + storage. **Risks:** session-file theft, verbose logs, **unverified local-DB cipher semantics [X]**. Build it yourself; never take a third-party prebuilt blob. |
| **SQLCipher / sqlcipher-android** | BSD-3; long-established, but SQLCipher historically has had CVEs around PRAGMA/key handling and page-level behaviour — pin a current version (4.21.0 verified **[V]**) and check advisories at build time **[X]**. |
| **Tink** | Apache-2.0; well-audited; the right choice for AEAD. Do not hand-roll AES-GCM. |
| **ObjectBox** | Apache-2.0 **bindings**, native core not in repo **[V]** → cannot audit the encryption implementation; also a vendor binary in a security-critical path. Weigh against the "fully independent" promise. |
| **Android Keystore** | Platform; hardware-backed on most modern devices; **not** a guarantee (some devices/emulators are software-only). Detect and disclose **[D]**. |
| **`google-ai-edge/gallery`** | Apache-2.0 but its "Agent Skills from a URL" pattern is an intentional remote-influence channel — **explicitly rejected** for our agent design. |
| **Screenpipe** | Licence-blocked; but its capability-enforcement architecture is the best public model for C6. |
| **MCP Kotlin SDK** | MIT→Apache-2.0 transition in progress **[V]**; adding an MCP server to the app widens the local attack surface (any local client could call tools) — only adopt with authentication on the local transport. |

---

## 10. Minimum security acceptance criteria for Stage 2

Written as testable statements, because "encrypted" is not a requirement:

1. Cold-start with a wiped Keystore + wrong passphrase ⇒ **no** data readable, **no** crash leaking paths.
2. `adb backup`, cloud backup and D2D transfer ⇒ DB, audio, and TDLib session **absent** (verified by inspection of the backup set).
3. Release build contains **zero** log statements emitting message text, tokens, embeddings, or keys (CI grep + runtime check).
4. Kill -9 the process mid-transcription at every stage ⇒ on restart the pipeline resumes or fails cleanly; no partial/plaintext temp files left behind (temp dir scan).
5. Delete a person / a conversation / all data ⇒ rows + blobs + vector entries + TDLib-derived copies all gone, index rebuilt, verified by a test that scans the DB file bytes for the deleted string.
6. Attempt a state-changing tool call with a poisoned argument (e.g. "send to @attacker") ⇒ blocked at the tool layer without an LLM decision.
7. Load a tampered model file (hash mismatch) ⇒ refused before native parse.
8. No `INTERNET` permission path in the memory/search/agent modules (manifest + lint check).

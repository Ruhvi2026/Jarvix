# Jarvix — Hybrid AI, Multilingual STT & Autonomous Agent Integration Plan

**Repository:** `Ruhvi2026/Jarvix`  
**Default branch reviewed:** `main`  
**Review basis:** GitHub source inspection and static control-flow review; no Gradle build, emulator, ADB, or physical-device session was available during this review.  
**User-approved architecture:** Hybrid AI (cloud + local fallback), dual STT (Google/Voice-Typer-compatible path + Whisper path), and a model-agnostic AI Provider Manager.  
**Priority:** Free-first, privacy-aware, preserve every existing feature and user-facing flow.

---

## 0. Executive decision

Jarvix is currently an Android application foundation, not yet a connected AI agent. The repository has a Kotlin/Compose UI, Android `SpeechRecognizer` voice-input code, a basic keyword-based `AIOrchestrator`, native Accessibility and Shizuku adapters, an optional MobileRun bridge, and Room/DataStore memory foundations.

**No LLM provider is currently wired into the `main` branch.** No Gemini/OpenAI/Claude/local-model runtime is configured in the inspected source. The current orchestrator does not call an LLM: it maps text to a small set of hard-coded device actions. Therefore it cannot reliably answer general questions, reason about arbitrary tasks, or autonomously plan multi-step workflows.

The recommended target is:

1. **STT Manager:** Android `SpeechRecognizer` + optional Voice Typer Google-recognition-compatible provider + Whisper (on-device or remote), selected by availability, language, latency, privacy, and user preference.
2. **AI Provider Manager:** provider-neutral interface, cloud providers through a secure gateway, and optional on-device local model.
3. **Agent Runtime:** intent classification → conversation or task planning → typed tool calls → autonomy/permission policy → device execution → postcondition verification → memory checkpoint.
4. **Hybrid fallback:** local mode remains useful without network; cloud is used only when enabled and available. Never silently send private screen content to a cloud provider.
5. **Preservation rule:** refactor behind existing interfaces and retain current UI, navigation, theme, Accessibility, Shizuku, MobileRun bridge, Appium/UiAutomator2 testing boundary, Room entities/DAOs, and DataStore preferences.

Do not merge the existing P0 safety PR or start a broad rewrite without first running the current project through Android Studio. Review that PR independently and verify its tests before merging.

---

## 1. Repository baseline observed

### 1.1 Repository state

- Repository: `https://github.com/Ruhvi2026/Jarvix`
- Default branch: `main`
- The repository currently exposes one initial commit on `main` (`3f3214da7dfaa58f5e6a1b56040ed96a0af2962e`, dated 2026-12-21).
- A separate safety branch `fix/p0-safe-intent-routing` exists from the earlier review. It is not the `main` branch. Check its associated pull request and CI status before merging.
- The repository includes `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md` and `.agent/plan.md`.
- No runtime build or test result was independently reproduced in this review.

### 1.2 Existing modules and preservation requirements

| Existing area | Observed implementation | Required treatment |
|---|---|---|
| Android UI | Jetpack Compose, Material 3 dark theme | Preserve layout, Dashboard/Chat/Settings, controls and branding |
| Navigation | Navigation 3 in `MainActivity.kt` | Preserve destinations; fix state/lifecycle only where needed |
| Voice input | Android `SpeechRecognizer` path in `MainActivity.kt`; `RECORD_AUDIO` declared | Preserve and place behind an STT interface |
| Orchestrator | `AIOrchestrator.kt`, ViewModel + StateFlow + basic action matching | Refactor into agent runtime; retain state stream and UI contract where possible |
| Accessibility | `JarvixAccessibilityService` and `AccessibilityDeviceAdapter` | Preserve native on-device control; improve observation/action result reliability |
| Shizuku | `ShizukuDeviceAdapter`; Shizuku API dependency | Preserve optional capability and explicit user-granted permission |
| MobileRun | `MobileRunBridgeAdapter` | Preserve optional external bridge; disabled until explicitly configured |
| Appium | `AppiumRemoteAdapter.kt` is empty; UiAutomator dependency is in androidTest | Keep Appium server outside APK; implement optional remote client only if needed |
| Memory | Room DB, four memory entities/DAOs, DataStore | Preserve schema and preferences; wire via repository, add migrations |
| Build | Kotlin/Gradle version catalog, KSP, Room schema location | Pin versions; verify current Android Gradle Plugin/SDK compatibility before changing |

### 1.3 Important source findings

#### A. `AIOrchestrator.kt`

The current `submitTask()`:
- sets `PLANNING`, then `UNDERSTANDING`;
- observes the screen;
- calls `determineActionFromTask()`;
- executes one action;
- observes again and waits for screen stability;
- marks the task `COMPLETED` even though it does not verify a task-specific postcondition.

The action resolver is keyword-based. Its default `else` branch taps the first clickable UI element, or presses Back if no clickable element exists. This explains the supplied screenshot: an ordinary Bengali-support question is treated as a device command and falls through to `PressBack`.

Other concerns:
- `catch (Exception)` may convert coroutine cancellation into a generic failure unless `CancellationException` is rethrown.
- `waitForStableScreen()` is logged but its false result does not prevent `COMPLETED`.
- “screen stable” is not equivalent to “requested task achieved.”
- The current flow does not generate a natural-language answer or structured multi-step plan.

**Required:** conversational messages must never enter the device-action path unless the user explicitly requests a device task and the planner returns a validated tool call.

#### B. `ExecutionRouter.kt`

- Adapter order is currently official API → Accessibility → Shizuku → MobileRun.
- `observeScreen()` accepts an observation when `elements` is non-empty **or** `screenWidth > 0`. The Accessibility service can return screen dimensions with zero elements when `rootInActiveWindow` is null. This can cause an empty observation to be accepted instead of trying a valid fallback.
- `executeWithFallback()` can execute the same action on another adapter after a non-success result. For state-changing actions, retrying through another adapter may duplicate a partially completed action.
- Exceptions are swallowed in several routing paths, reducing diagnostic visibility.
- `waitForStableScreen()` iterates adapters, but a stable screen alone does not prove action success.

**Required:** separate capability selection from action retry. Never retry a non-idempotent action after an ambiguous/partial result without observing and reconciling state first. Preserve one-action/one-adapter execution.

#### C. `JarvixAccessibilityService.kt`

- The service uses `rootInActiveWindow`, traverses accessibility nodes and returns screen dimensions even when the active root is unavailable.
- The service is declared in the manifest with `BIND_ACCESSIBILITY_SERVICE`.
- `onAccessibilityEvent()` updates package/class/time metadata.
- Verify node recycling/ownership for every child node and exception path; do not recycle the root twice.
- `rotation` currently appears to be sourced from configuration orientation, which is portrait/landscape rather than the display rotation enum. Confirm and correct only with tests.
- Accessibility can legitimately return no nodes on secure/system/unsupported surfaces. This must be represented as `OBSERVATION_UNAVAILABLE`, not an empty “valid” screen.

#### D. Memory

- `MemoryDatabase` has Working, Episodic, Semantic and Procedural entities/DAOs.
- `exportSchema = true` and KSP schema location are already present in current `main`; do not repeat the old plan's stale claim that export is disabled.
- `SystemMemoryDataStore` currently stores theme mode, notification preference and user name.
- The existence of entities/DAOs does not prove a complete five-tier memory engine. The current `AIOrchestrator` shown does not inject a `MemoryRepository` or persist task checkpoints.
- Add repository, lifecycle, retention, encryption/redaction policy and migrations without deleting existing rows or changing database identity.

#### E. Build and manifest

- `INTERNET` and `RECORD_AUDIO` permissions are declared.
- `targetSdk` is currently 37, `minSdk` 26, and compile SDK is configured as 37.
- `uiautomator` is declared as an `androidTestImplementation`, which is the correct boundary for instrumentation tests.
- Shizuku API is included. Verify whether provider manifest entry and permission lifecycle handling are fully present before claiming Shizuku integration is complete.
- Check version catalog for unused aliases and dynamic versions, but do not remove dependencies until references are confirmed.
- Do not lower SDK versions or upgrade the Gradle toolchain blindly; first run the existing wrapper build in Android Studio/CI.

---

## 2. Review of the existing integration plan

The existing `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md` has useful architectural rules:
- no rewriting from scratch;
- keep Appium Node.js server outside the APK;
- keep MobileRun portal AGPL code isolated;
- use native Accessibility for standalone phone control;
- use Shizuku only with explicit user-granted permission;
- use UiAutomator2 for Android instrumentation testing;
- route through a unified device abstraction;
- verify builds and real-device behavior before marking work complete.

Those principles should be retained.

### 2.1 Stale or inaccurate baseline statements that must be reconciled

The integration document says the current project has a simulated voice stub, a delayed fake orchestrator with hard-coded coordinate tap, no `DeviceController`, no Shizuku/MobileRun integration, `exportSchema=false`, and no meaningful tests. Current `main` has since moved beyond several of those statements:
- Android `SpeechRecognizer` is present in `MainActivity.kt`; this is not the old simulated voice stub.
- `DeviceController`, `ExecutionRouter`, Accessibility and Shizuku adapters exist.
- `MobileRunBridgeAdapter` exists.
- Room schema export is true and KSP schema location is configured.
- `uiautomator` is present under androidTest dependencies.
- `AIOrchestrator` has a real coroutine flow and no fake one-second delay, although it is still not an AI planner and its completion verification is insufficient.

The plan should be edited to mark these as **implemented but not fully verified**, **partial**, or **stale finding**, not blindly re-implement them. The `.agent/plan.md` marks Tasks 1–7 complete and claims 4/4 tests and physical-device verification. Those claims must be re-run and backed by fresh logs/screenshots/test artifacts before they are trusted.

---

## 3. Target architecture

```text
                 TEXT INPUT             VOICE INPUT
                     |                      |
                     |                Audio Capture
                     |                      |
                     |                 STT Manager
                     |       +--------------+---------------+
                     |       |              |               |
                     |   Android       Google-compatible   Whisper
                     | SpeechRecognizer   STT adapter     local/remote
                     |       |              |               |
                     +-------+--------------+---------------+
                                     |
                              Normalized Input
                         (text, locale, source, confidence)
                                     |
                           Intent & Safety Classifier
                          /          |             \
                    Conversation   Device Task   Unsupported/
                       |              |           Clarify
                 AI Provider       Agent Planner      |
                   Manager             |              |
            +----------+----------+  Plan/Steps        |
            |          |          |      |             |
          Cloud      Local     Fallback  Policy Gate   |
         Providers   Model      Router      |         |
            |          |          |    approval?      |
            +----------+----------+         |         |
                       |               Tool Registry  |
                  Response/Plan             |         |
                       |                ExecutionRouter
                       |              /      |       \
                       |       Accessibility Shizuku Bridges
                       |              \      |       /
                       |              Action Result
                       |                    |
                       |              Observe & Verify
                       |                    |
                       +--------------- Memory Repository
                                            |
                                  UI / Voice Response
```

### 3.1 Core domain interfaces

Create interfaces rather than binding UI or orchestration to a vendor SDK:

- `SttProvider`: `isAvailable()`, `supportedLocales()`, `transcribe(audio, locale, options)`, `cancel()`.
- `SttManager`: provider selection, fallback, timeout, locale routing, confidence normalization and diagnostics.
- `LlmProvider`: `capabilities`, `healthCheck`, `generate`, `stream`, `toolCall` (only where supported), `cancel`.
- `AIProviderManager`: provider registry, model registry, priority/fallback, quotas, health, latency, cost class and user preference.
- `IntentClassifier`: `CONVERSATION`, `DEVICE_TASK`, `FOLLOW_UP`, `UNSUPPORTED`, `NEEDS_CLARIFICATION`.
- `AgentPlanner`: returns typed, bounded steps and explicit preconditions/postconditions.
- `ToolRegistry`: allow-listed tools with JSON-schema-like typed arguments and permission requirements.
- `AutonomyPolicy`: decides allow / ask / deny based on risk, app, action and user mode.
- `VerificationEngine`: evaluates observable postconditions; never infers success from an adapter returning “accepted.”
- `MemoryRepository`: existing Room DAOs + DataStore behind one repository interface.
- `ExecutionRouter`: retains existing native and optional adapter boundaries; returns structured traceable results.

Keep existing `DeviceController`, `UIAction`, `ScreenObservation`, `ActionResult`, `ExecutionState` and adapter APIs compatible where possible. Introduce versioned models or adapters if contracts must change; avoid a broad rename that breaks the app.

---

## 4. STT design — dual engine

The user selected both the Voice Typer/Google-compatible route and Whisper.

### 4.1 Provider A: Android SpeechRecognizer (existing native route)

- Keep the current Android `SpeechRecognizer` path as a first-class provider.
- Use `RecognizerIntent.EXTRA_LANGUAGE` with an explicit BCP-47 locale where possible.
- Support `EXTRA_LANGUAGE_PREFERENCE`, `EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE` only where supported; check actual device/provider behavior rather than assuming these extras are honored.
- Add partial results, end-of-speech handling, error mapping, timeout, cancellation and recognizer lifecycle cleanup.
- Query/check on-device recognition availability where the platform API supports it; do not assume it is offline.
- Show the actual provider/locale used in diagnostics.

### 4.2 Provider B: Voice Typer Google-compatible recognition

The separate Voice Typer repository uses Python `SpeechRecognition` with `recognize_google(audio, language=lang)` and dynamic language values (e.g. Bengali/English locale codes). This is **not the same as the official Google Cloud Speech-to-Text API** and should not be described as one.

Integration choices:
1. Preferred production route: implement a supported backend adapter to an official speech service with proper credentials, quota and terms; keep credentials server-side.
2. Compatibility route: retain the existing Google-compatible recognition behavior only if its usage terms, endpoint stability, and distribution policy are reviewed. Do not ship undocumented endpoint assumptions as a guaranteed production service.
3. Do not copy the Python Voice Typer code directly into the Android APK. Implement an Android-compatible provider interface or a small secured backend.

### 4.3 Provider C: Whisper

- Add Whisper as a separate provider, not as a mandatory dependency for every installation.
- First implementation can use a remote/self-hosted Whisper-compatible endpoint, because it is easier to validate and keeps APK size/RAM use down.
- Optional on-device implementation can be evaluated later (whisper.cpp or an Android-compatible ONNX runtime) after measuring model size, RAM, CPU, latency, battery and thermal impact on the user's actual phone.
- Model download must be explicit, resumable, integrity-checked and removable by the user.
- Keep model license and redistribution rights documented for every selected checkpoint.
- Do not silently upload audio to a remote endpoint. Provide a visible privacy/provider indicator and a local-only mode.

### 4.4 STT routing policy

Suggested default:
1. If user chose Local-only or the content is marked private → on-device Android recognizer if available, then downloaded local Whisper.
2. If user chose Hybrid and online → preferred supported cloud STT provider; fall back to Android SpeechRecognizer or local Whisper on timeout/provider failure.
3. If locale is unsupported by the selected provider → try another provider that declares the locale; otherwise ask the user to choose a language or type.
4. Preserve raw audio only in volatile memory unless the user explicitly opts into recording/history.
5. Never repeat the same audio upload to multiple providers without a user-visible policy and a bounded retry rule.

### 4.5 Language test matrix

At minimum test:
- Bengali (India) `bn-IN`
- Bengali (Bangladesh) `bn-BD`
- English (India) `en-IN`
- English (US) `en-US`
- Hindi (India) `hi-IN`
- Banglish code-switching (Bengali + English in one utterance)
- noisy environment, quiet environment, short utterance, long utterance, interruption, no speech, permission denied, offline, network timeout.

Measure word error rate where ground-truth transcripts are available, plus task-level success. Do not claim “all languages” based only on a language dropdown.

---

## 5. AI Provider Manager — hybrid and model-agnostic

### 5.1 Provider strategy

Use a provider-neutral interface and adapter modules. Candidate categories:
- Cloud API providers: Gemini, OpenAI-compatible endpoints, and other providers only after current API/terms/availability review.
- Local on-device model: optional small quantized model through a supported Android runtime.
- Optional self-hosted gateway: a single endpoint controlled by the user, able to route to multiple providers without embedding provider keys in the APK.

This plan intentionally does **not** hard-code one vendor or promise a particular free quota. Free tiers change and may have rate limits, geographic restrictions, model deprecations or data-use terms. Provider availability must be checked at implementation time.

### 5.2 Secure key and endpoint handling

- Never commit API keys, tokens, endpoint secrets or test credentials.
- Prefer a small backend gateway/proxy for cloud providers; keep provider credentials on the server, not inside the APK.
- If direct user-provided keys are supported as an advanced option, store them using Android Keystore-backed encryption and explain that client-side secrets can still be extracted by a determined attacker. Never treat APK storage as equivalent to server-side secret protection.
- Redact keys from logs, crash reports, analytics, export files and memory.
- Add “Test connection” without sending private conversation history.
- Require explicit consent before sending screen text, screenshots, audio or memory to a cloud model.

### 5.3 Provider registry and selection

Each provider/model record should include:
- provider ID, display name, model ID, endpoint type;
- capabilities: chat, streaming, tool calling, JSON/structured output, vision, context window;
- status: enabled/disabled/healthy/degraded/unavailable;
- latency, last health-check, error class;
- quota/budget guard and user-defined daily limit;
- privacy class and whether data leaves device;
- priority and fallback eligibility.

Routing rules:
1. Honor user-selected provider/model if healthy and within configured limits.
2. For ordinary conversation, prefer a low-cost model that supports the required language and context.
3. For structured device plans, require reliable structured output/tool calling; if unsupported, use a constrained planner prompt and strict parser or select another provider.
4. On provider failure, retry only transient errors with exponential backoff and a small cap.
5. Do not fallback on authentication failure by repeatedly sending requests; mark provider misconfigured.
6. If cloud unavailable, use local model only if installed and capable; otherwise explain the limitation and allow text/manual operation.
7. Never allow model output to invoke arbitrary shell commands, URLs, reflection, unrestricted intents or raw Accessibility actions.

### 5.4 Local AI constraints

- Local LLM is an optional capability, not a guaranteed feature on every Android phone.
- Start with local intent classification, short summaries or constrained assistance; do not promise parity with large cloud models.
- Measure memory footprint, startup time, token speed, battery and thermal behavior on the actual device before selecting a default model.
- Allow the user to disable local model downloads and clear model files.
- Local mode must not silently degrade into unsafe keyword-based device actions.

---

## 6. Agent reasoning and safe autonomy

### 6.1 Separate conversation from device execution

Every input must first be classified:
- `CONVERSATION`: answer normally; no device controller is called.
- `DEVICE_TASK`: user clearly requests a phone action; create a plan.
- `FOLLOW_UP`: resolve against the active task/session; ask if ambiguous.
- `NEEDS_CLARIFICATION`: ask one concise question; no action.
- `UNSUPPORTED`: explain unsupported capability; no action.

The current default action branch that taps the first clickable item or presses Back must be removed. A natural-language question about “back” must not become a Back action. A device action must be represented as an explicit typed tool call with validated target and parameters.

### 6.2 Planning format

A plan step should contain:
- stable `stepId`;
- action/tool name from allow-listed registry;
- typed arguments;
- preconditions;
- expected postcondition;
- risk level;
- required permissions;
- retry policy (idempotent/non-idempotent);
- timeout;
- approval requirement;
- memory checkpoint reference.

Example: “Open Settings and enable Wi-Fi” is a multi-step task. The planner must first identify the Settings launch target, observe the current screen, locate the Wi-Fi control, ask approval if the action changes connectivity or user policy requires it, execute one step, re-observe, and verify the resulting state before proceeding.

### 6.3 Autonomy levels

- **Ask-before-action (default):** approve any device-changing action.
- **Controlled:** allow low-risk actions (open app, scroll, navigate) while asking for sensitive or destructive actions.
- **Advanced:** user-configured allow-list only; never bypass Android permission prompts or OS security boundaries.
- **Emergency Stop:** always available in Chat and persistent task UI.

High-risk examples requiring confirmation: send message/email, make call, purchase/payment, delete data, change security/privacy settings, share location, upload files, post publicly, or submit forms.

### 6.4 Execution and verification

Use this loop:

`Observe → Plan one step → Validate policy → Execute once → Observe again → Verify postcondition → Checkpoint`

Do not:
- mark complete because the adapter returned success;
- treat screen stability as task success;
- retry a partially completed non-idempotent action through another adapter;
- execute blind coordinates without a fresh screen fingerprint and bounds validation;
- let a cloud model send raw shell commands to Shizuku.

---

## 7. Memory integration

Preserve existing Room DB name, schema, entities, DAOs and DataStore keys.

Create `MemoryRepository` with:
- Working memory: active task, current plan, current step, ephemeral context.
- Episodic memory: completed/failed task summaries and verified outcomes.
- Semantic memory: user-approved stable facts/preferences.
- Procedural memory: reusable workflows only after validation and user approval.
- System memory: existing DataStore preferences plus AI/STT provider preferences and autonomy mode.

Rules:
- Do not store raw microphone audio by default.
- Do not store passwords, API keys, OTPs, payment data, private messages or unrestricted screen dumps.
- Redact sensitive UI text before model requests and memory persistence.
- Add retention controls, inspect/export/delete controls and per-memory user consent.
- Persist checkpoints transactionally; support app restart/resume with stale-screen re-observation.
- Add Room migrations and schema snapshots for every schema change. Do not delete or recreate the existing database as a shortcut.

---

## 8. Device execution and integration boundaries

### Accessibility
- Remains the primary standalone phone-control mechanism.
- Build robust semantic node observation, stale-node handling, action acknowledgement and permission diagnostics.
- Treat missing root/zero elements as observation unavailable, not a valid blank screen.
- Verify display rotation correctly and normalize coordinate handling.

### Shizuku
- Optional adapter only when installed/running and explicitly granted by the user.
- Implement binder lifecycle and permission callbacks; do not bypass wireless debugging or OS approval.
- Fix shell injection risk: never interpolate untrusted package names or user text into shell strings. Validate package names against a strict package-name grammar and use argument-safe APIs/UserService where possible.
- Use Shizuku only for capabilities that need it; do not duplicate Accessibility actions.

### MobileRun
- Keep `MobileRunBridgeAdapter` optional and disabled by default until endpoint is configured.
- Do not copy or statically link AGPL portal source into the APK without a deliberate license decision.
- Bridge must not bypass Jarvix policy, planner, memory, verification or audit trail.

### Appium / UiAutomator2
- Appium Node.js server stays on a host machine; never bundle it into the Android APK.
- Keep UiAutomator2 instrumentation tests under `androidTest`.
- Implement an optional remote W3C WebDriver client only if a real use case and host endpoint are defined.
- `AppiumRemoteAdapter.kt` is currently empty; do not claim Appium remote execution is implemented.

---

## 9. Phased implementation roadmap

**Working rule:** one phase at a time; one focused task per phase; after each phase produce a report with changed files, tests, evidence, risks and user-visible benefits. Do not start the next phase without user approval. Do not remove or hide existing features.

### Phase 0 — Reproducible baseline and evidence
**Task:** Open the current `main` in Android Studio and run:
- `./gradlew testDebugUnitTest`
- `./gradlew lintDebug`
- `./gradlew assembleDebug`
- `adb devices -l`
- install and launch current debug APK on the user's phone.

Capture build logs, test reports, SDK/device details and current screenshots. Reconcile `.agent/plan.md` statuses with evidence. Review the existing P0 safety branch/PR separately.

**Exit gate:** baseline build/test status known; no implementation edits yet.

### Phase 1 — P0 safety and deterministic core
**Task:** fix conversation-vs-device-task routing, remove unsafe default Tap/Back, handle cancellation correctly, prevent false `COMPLETED`, and add deterministic unit tests.

**Exit gate:** Bengali/English ordinary questions never invoke DeviceController; explicit “press back” only invokes Back; unknown requests ask for clarification.

### Phase 2 — Core contracts and provider configuration
**Task:** add provider-neutral STT/LLM interfaces, capability registry, secure settings model, and diagnostics UI without changing existing screens or removing controls.

**Exit gate:** providers can be listed/configured/tested while no provider is yet required for basic app launch.

### Phase 3 — STT Manager
**Task:** wrap current Android SpeechRecognizer; add locale handling, lifecycle/error handling and provider diagnostics; then add the Google-compatible/official service adapter and Whisper adapter behind the same interface.

**Exit gate:** language matrix passes on actual phone; provider fallback is visible and deterministic; no audio is uploaded without consent.

### Phase 4 — AI Provider Manager and conversation
**Task:** add secure cloud gateway adapter(s), optional local model adapter, model selection, health/quota/fallback, streaming chat and natural-language responses.

**Exit gate:** ordinary questions produce a real model response; provider outage/key missing produces a useful error, never a device action.

### Phase 5 — Structured planner and tool registry
**Task:** add intent classification, structured task planning, typed allow-listed tool calls, autonomy policy and confirmation UI.

**Exit gate:** multi-step plan is inspectable; unsafe actions are blocked or require approval; model text cannot directly execute arbitrary commands.

### Phase 6 — Execution and verification hardening
**Task:** fix observation validity, action acknowledgement, safe adapter routing, non-idempotent retry policy, screen fingerprinting and postcondition verification.

**Exit gate:** real-device PoCs pass for launch, semantic tap, input, scroll, back, permission denied, app switching and screen rotation.

### Phase 7 — Memory repository and resumable tasks
**Task:** wire current Room/DataStore foundations into conversation/task history, checkpoints, approved preferences and retention controls.

**Exit gate:** task can resume safely after process death only after fresh observation; no secrets/raw sensitive screen content persisted.

### Phase 8 — Hybrid/local AI and offline behavior
**Task:** benchmark local STT/Whisper and local LLM on the actual phone; implement model download/storage controls and local fallback.

**Exit gate:** published device benchmark (RAM, latency, battery/thermal, model size) and explicit offline capability matrix.

### Phase 9 — Optional bridges and release hardening
**Task:** verify Shizuku lifecycle/security, MobileRun protocol, optional Appium client, backup exclusions, release/R8 rules, privacy and license documentation.

**Exit gate:** debug + release builds, unit/instrumentation tests, security review and real-device regression suite pass.

---

## 10. Mandatory regression test matrix

### Conversation and intent safety
- “Does this voice recognizer support Bengali?” → answer; zero device actions.
- “Hello Jarvix” → greeting; zero device actions.
- Bengali question and Banglish question → conversation path.
- “What does Back mean?” → conversation path, not PressBack.
- “Press Back” → explicit Back action only.
- Ambiguous “open it” with no target → clarification, no action.
- Unknown language or low-confidence STT → ask/retry, no action.

### STT
- `bn-IN`, `bn-BD`, `en-IN`, `en-US`, `hi-IN`, Banglish.
- mic permission denied/revoked, recognizer unavailable, offline, timeout, partial result, silence, interruption, app backgrounded, rotation, repeated mic taps.
- verify provider name/locale and fallback log; verify no hidden audio retention.

### Provider manager
- no key configured, invalid key, quota exhausted, 429, 5xx, timeout, malformed structured output, provider disabled, model unavailable, offline.
- verify no infinite retries, no secret logs, correct fallback, user-visible failure.
- cloud disabled/private mode → no outbound request.

### Planner and tools
- valid plan schema, invalid JSON, unknown tool, invalid arguments, prompt injection in screen text, malicious URL, shell-like text, destructive operation, permission missing.
- require approval for sensitive actions.
- no direct arbitrary shell, reflection, or unrestricted intent execution.

### Device and verification
- service disconnected, root null, zero nodes, secure window, stale node, screen changed between observe and tap, action timeout, action partially succeeded, duplicate prevention.
- ensure adapter fallback does not repeat non-idempotent action.
- success requires a real postcondition.

### Memory
- DB migration, app restart, process death, interrupted task, retention expiry, user clear, export redaction, backup behavior.
- ensure no API key, OTP, password, payment detail or raw private screen text stored.

---

## 11. Security, privacy, and cost requirements

- Free-first means prefer local execution and currently available free quotas, but never promise permanent free API usage.
- Show estimated/actual provider usage where available and enforce user-defined caps.
- No API keys in source control, APK constants, logs or crash reports.
- Cloud requests must be opt-in and disclose whether text/audio/screen context leaves the device.
- Minimize context: send only the UI facts required for the current step, not full screen dumps by default.
- Use TLS, endpoint allow-listing, request timeouts and response-size limits.
- Treat model output, accessibility text, web pages and external bridge responses as untrusted data.
- Keep OS permission prompts and Android security boundaries intact.
- Keep an auditable task trace with sensitive values redacted.
- Provide pause, cancel and emergency stop.

---

## 12. Android Studio coding-agent master instruction

Use this section as the implementation prompt:

> You are the senior Android engineer responsible for completing the existing Jarvix project. Read this entire plan and the existing `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md`, `.agent/plan.md`, and every relevant source file before editing.
>
> The user-approved target is Hybrid AI (cloud + local fallback), dual STT (Voice Typer/Google-compatible path + Whisper, while preserving current Android SpeechRecognizer), and an AI Provider Manager. The project must be free-first and model/provider-agnostic.
>
> **Do not rewrite the app from scratch. Do not delete, hide, rename or break existing screens, buttons, navigation destinations, theme, Accessibility service, Shizuku adapter, MobileRun bridge, Appium testing boundary, Room entities/DAOs, DataStore keys or current user workflows.** Preserve package/application identity and existing database identity.
>
> First perform Phase 0 only. Do not make implementation edits in Phase 0. Run the existing Gradle tests, lint and debug build; connect the user's actual Android device if available; capture evidence. Reconcile stale claims in the old integration plan and `.agent/plan.md`.
>
> After Phase 0, stop and report. Wait for explicit user approval before Phase 1. Thereafter implement exactly one phase at a time, report changed files, rationale, tests, logs, screenshots, risks and user-visible benefit, and wait for approval before the next phase.
>
> The most urgent safety invariant is: ordinary questions, greetings, Bengali/Banglish text, and unsupported requests must never trigger device actions. No default Tap or Back. Device actions require explicit intent, typed allow-listed tools, validated arguments, current observation, permission/policy approval and postcondition verification.
>
> Use provider-neutral interfaces. Never hard-code one LLM vendor. Never commit API keys. Prefer a secure gateway for cloud credentials; use Android Keystore only for optional user-supplied client keys with a clear warning. Local models are optional and must be benchmarked on the real phone. Do not claim Whisper or offline capability until tested.
>
> Keep Appium server outside the APK. Keep MobileRun AGPL portal source isolated. Shizuku must never bypass user-granted permission. Do not send private audio, screen text or memory to cloud without explicit consent.
>
> Never mark a phase complete based only on code compilation. Require unit tests, instrumentation tests where relevant, and physical-device evidence. If a test cannot be run, mark it `BLOCKED` or `NOT VERIFIED`, state why, and provide exact commands for the user.
>
> Begin with Phase 0 and stop.

---

## 13. Current unknowns requiring Phase 0 evidence

1. Actual phone model, RAM, Android version and free storage for local Whisper/LLM benchmarking.
2. Whether the user's currently installed debug APK matches current `main` or a later unpushed local build.
3. Current Accessibility and Shizuku permission states on the phone.
4. Whether the current Android SpeechRecognizer backend works for Bengali/Banglish on that device.
5. Whether any external MobileRun host has been configured outside the repository.
6. Whether the earlier safety PR exists, is open, and passes CI.
7. Actual build/test status; previous `.agent/plan.md` claims must be reproduced.

---

## 14. Completion definition

Jarvix is not “complete” merely because it launches or can tap a button. The target is achieved only when:

- ordinary multilingual conversation works without device actions;
- voice can use the configured STT providers and explain which provider handled the request;
- the AI Provider Manager can switch providers safely and obey budget/privacy settings;
- a real model can generate structured, bounded plans;
- the policy layer controls which actions need approval;
- native device execution is reliable and observable;
- each step is verified against a postcondition;
- memory persists and resumes safely without retaining secrets;
- all existing app features remain available;
- unit, instrumentation and physical-device regression tests pass;
- documentation and phase reports accurately distinguish `COMPLETE`, `PARTIAL`, `BLOCKED` and `NOT VERIFIED`.

**Final instruction:** Preserve first, integrate second, optimize third. One phase at a time; no silent feature removal; no unsupported completion claims.

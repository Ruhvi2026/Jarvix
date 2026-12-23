# Jarvix — Code Audit, Screenshot Diagnosis & Remediation Specification

**Prepared:** 22 December 2026  
**Repository:** https://github.com/Ruhvi2026/Jarvix  
**Branch reviewed:** `main`  
**Reviewed commit:** `3f3214da7dfaa58f5e6a1b56040ed96a0af2962e` (`Initial commit of Jarvix AI Companion`)  
**Package:** `com.example.jarvix`  
**Purpose:** This document is an implementation-ready instruction set for the Android Studio coding agent. It consolidates the existing `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md`, the project's A-to-Z Universal Autonomous AI Agent implementation guide, the current source-code findings, and the user's runtime screenshot.

> **Important verification boundary:** The repository was inspected through GitHub source access. The uploaded screenshot was visually reviewed. The deterministic Kotlin control-flow was statically simulated by translating the current branch logic into a small test model. This is **not** a Gradle build, execution of the Kotlin APK, Android Emulator run, ADB session, or test on the user's physical phone. No connected Android device/ADB session is available to this audit. Do not interpret the static simulation as device verification.
>
> **Change boundary:** This audit did not modify the GitHub repository or the installed APK. It produces the full remediation specification and coding-agent instructions so changes can be made in Android Studio, built, and verified against the actual phone without silently replacing existing features.

---

## 1. Executive diagnosis

### Main diagnosis

The immediate failure shown in the screenshot is caused by the current `AIOrchestrator` treating **every user message as a device-automation request**. There is no conversational answer path or LLM-based intent classification in the current orchestrator. When a message does not match a few English action keywords (`open`, `launch`, `back`, `scroll`, `tap`, `click`, `type`, `input`), the code falls into a generic branch:

- If a clickable UI element is present, it taps the first clickable element, regardless of what the user asked.
- If no clickable UI element is present, it issues `PressBack`.

The user's question — `does this voice recognizer support Bengali` — matches none of the supported action keywords. The screenshot reports `0 UI elements detected`, so the exact source-code path predicts `PressBack`. The Accessibility service then reports a failed global Back action, which is surfaced as `EXECUTION_FAILED`.

This is a **confirmed source-level root cause** for the incorrect action selection. The exact runtime reason why the screenshot's screen observation contained zero elements is **not yet confirmed**; it needs diagnostics and a physical-device test.

### Highest-priority defects

| Priority | Finding | Impact |
|---|---|---|
| P0 | No conversation route; all text/voice input goes to device action parser | Questions and normal chat trigger phone actions instead of answers |
| P0 | Unknown-intent fallback taps first clickable item or presses Back | Unsafe, unrelated, and unpredictable device actions |
| P0 | Orchestrator marks a task completed without checking its expected postcondition | False success can be reported |
| P0 | Empty UI hierarchy can be accepted as a valid observation | Router may stop before trying a usable observation route |
| P1 | Adapter fallback may repeat an action after an ambiguous failure | A partially completed action may happen twice |
| P1 | Shizuku uses fixed screen geometry and fixed scroll coordinates | Coordinates can be wrong on the actual phone |
| P1 | Shizuku target resolution needs bounds, but current action construction often supplies only text | Shizuku cannot reliably execute semantic targets |
| P1 | Shizuku shell commands interpolate package names and user text | Shell-injection risk; must be fixed before autonomous use |
| P1 | Memory database/DataStore are not wired into the orchestrator as a usable MemoryRepository | Tasks, context, and long-term memory are not actually persistent |
| P1 | Current tests do not cover the failing natural-language path, routing, or real device control | Existing green test count does not demonstrate product behavior |
| P2 | Speech recognizer has no explicit language-selection/configuration and no language test suite | Bengali/Banglish support is unknown on the installed recognizer |
| P2 | Appium adapter is empty; MobileRun screen observation discards UI elements | These integrations are not operational end-to-end |

---

## 2. Screenshot investigation

### What the screenshot shows

The screenshot displays:

- `Current Task: does this voice recognizer support Bengali`
- `Orchestrator State: FAILED`
- `Active Adapter: AccessibilityDeviceAdapter`
- `Captured screen observation: 0 UI elements detected.`
- `Step 3: Executing action -> PressBack`
- `Action result status: FAILED, errorCode: EXECUTION_FAILED`

### Source-code path that explains the screenshot

In `app/src/main/java/com/example/jarvix/orchestrator/AIOrchestrator.kt`, `submitTask()` always follows this general sequence:

1. Set state to `PLANNING`.
2. Obtain a `DeviceController` / `ExecutionRouter`.
3. Call `observeScreen()`.
4. Pass the text and observation to `determineActionFromTask()`.
5. Execute the returned `UIAction`.
6. If the action fails, mark the task `FAILED`.

The current `determineActionFromTask()` implementation has a default `else` block equivalent to:

```kotlin
else -> {
    val match = screenObs.elements.firstOrNull { it.isClickable }
    if (match != null) {
        UIAction.Tap(UiTarget(text = match.text))
    } else {
        UIAction.PressBack
    }
}
```

Therefore, for the screenshot's message and an empty element list, `PressBack` is the expected source-code result. This is not a speech-to-text failure: the text has already reached `submitTask()` and is displayed as the current task. The wrong behavior occurs after input reaches the orchestrator.

### Static branch simulation

The current branch logic was simulated using representative inputs. This is a source-logic simulation only, not execution of the Kotlin app:

| Input | Observation | Predicted selected action |
|---|---|---|
| `does this voice recognizer support Bengali` | 0 elements | `PressBack` |
| `Hello Jarvix` | 0 elements | `PressBack` |
| `বাংলায় আমাকে সাহায্য করো` | 0 elements | `PressBack` |
| `Hello Jarvix` | First clickable element is `Settings` | `Tap(Settings)` |
| `open WhatsApp` | Any observation | `LaunchTarget("WhatsApp")` |
| `click Settings` | Settings element matches | `Tap(Settings)` |

The last two cases expose further design problems: `open WhatsApp` passes a display label as if it were an Android package name, while a generic greeting can cause a tap on the first clickable element if one exists.

### What is not proven by the screenshot

The screenshot alone cannot establish whether `rootInActiveWindow` was null, the Accessibility service was disconnected, the active window was unavailable, the target app suppressed or hid its node hierarchy, or the user installed an APK built from exactly the reviewed commit. The current UI does not show a build SHA or detailed permission/adapter diagnostics. The remediation must record these facts explicitly rather than guessing.

---

## 3. Detailed source-code findings

### 3.1 `AIOrchestrator.kt` — P0, root cause

File: [AIOrchestrator.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/orchestrator/AIOrchestrator.kt)

**Confirmed findings:**

1. `submitTask()` assumes every message is an automation task. It has no `Conversation` result type, no LLM/provider interface, no natural-language intent classifier, no question-answering path, and no explicit `NOT_A_DEVICE_COMMAND` outcome.
2. `determineActionFromTask()` uses simple English keyword matching. Bengali and Banglish action phrases are not handled as a language-aware intent system.
3. Unknown input becomes first-clickable-element Tap or `PressBack`. This is the direct screenshot bug and must be removed, not merely patched for this one example.
4. `open WhatsApp` is treated as `LaunchTarget("WhatsApp")`; `JarvixAccessibilityService.launchTarget()` expects a package name for `getLaunchIntentForPackage()`. Add app-label-to-package resolution using the installed-app inventory permitted by Android, or ask the user to select the intended app. Do not hard-code popular package names into the core planner.
5. For a matched tap, the orchestrator constructs `UiTarget(text = ...)` and discards the matched element's bounds, role, enabled state, and other grounding evidence. This makes Shizuku's bounds-only target resolver unable to perform the same semantic action.
6. It calls `waitForStableScreen()` but does not require stability to be true, does not compare pre/post observations, and does not evaluate an expected postcondition. It then sets `COMPLETED` even if the expected UI state was not reached.
7. The current active-task guard is a state-list check, not a durable task queue or workflow lock. `WAITING_APPROVAL` is not included in the active list. Concurrent submission must be serialized or rejected atomically.
8. `catch (e: Exception)` can catch coroutine cancellation because `CancellationException` is an exception. Add an explicit cancellation branch and rethrow/preserve cancellation; do not overwrite `CANCELLED` with `FAILED`.
9. Task logs are in-memory `StateFlow` only. Task state/checkpoints are not persisted to Room.

**Required correction:** Replace the one-function keyword parser with a typed routing result, for example `ConversationRequest`, `DeviceTaskRequest`, `ClarificationRequired`, and `UnsupportedRequest`. The fallback for unclear/unknown intent must be a safe no-op/clarification, never a device action.

### 3.2 `ExecutionRouter.kt` — P0/P1, observation and fallback

File: [ExecutionRouter.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/device/controller/ExecutionRouter.kt)

**Confirmed findings:**

1. `observeScreen()` accepts an observation when either the UI element list is non-empty **or** `screenWidth > 0`:

```kotlin
if (obs.elements.isNotEmpty() || obs.screenWidth > 0) return obs
```

`AccessibilityDeviceAdapter` can return a zero-element observation with non-zero display metrics when `rootInActiveWindow` is unavailable. In that case the router treats the observation as usable and does not continue to another observation route. The screenshot's `0 UI elements` message is consistent with this behavior.

2. `getActiveAdapter()` returns the first configured adapter even when no adapter passes `isAdapterAvailable()`. Therefore `Active Adapter: AccessibilityDeviceAdapter` is not proof that the Accessibility service is actually connected. UI must distinguish `selected/preferred adapter`, `available adapter`, and `active successful adapter`.

3. `executeWithFallback()` attempts the same action on successive adapters whenever a prior adapter returns a non-completed result. A failed response does not always prove that no side effect happened. Before retrying a potentially side-effecting action through another adapter, re-observe and check its postcondition/idempotency. Do not blindly repeat a tap, text submission, send, publish, or other external action.

4. The router currently has no explicit `BLOCKED`, `LOW_CONFIDENCE_TARGET`, or `NO_OBSERVATION` outcome in its routing contract. It often collapses the failure to `EXECUTION_FAILED`, which loses useful diagnostic information.

**Required correction:** A screen observation is usable for semantic interaction only when it has valid provenance and sufficient data for the intended operation. Empty UI tree must be a diagnostic state; try a genuinely different available route if configured, otherwise return `NO_OBSERVATION`/`CAPABILITY_UNAVAILABLE` and stop. Never convert missing observation into a blind action.

### 3.3 `JarvixAccessibilityService.kt` — P1, observation quality and safe control

File: [JarvixAccessibilityService.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/accessibility/JarvixAccessibilityService.kt)

**Confirmed implementation already present:**

- The service now traverses `rootInActiveWindow` and captures text, content description, resource ID, class name, bounds, click/edit/scroll flags, enabled/visible state, and package name.
- It implements semantic `tap`, `longPress`, `inputText`, `scroll`, `swipe`, `pressBack`, `launchTarget`, and a screen-quiet wait.
- It recycles many obtained `AccessibilityNodeInfo` nodes.

This is more advanced than the old integration document's baseline, which claimed the service only logged package/class names and did not create a UI tree. Do not replace this implementation with the old stub.

**Remaining findings / verification requirements:**

1. `observeScreen()` returns an empty hierarchy if `rootInActiveWindow` is null. Record a structured reason and service state rather than returning an indistinguishable empty tree.
2. Wrap root/node traversal cleanup in `try/finally` where needed so exceptions do not leak node references.
3. `ScreenObservation.rotation` is currently populated from `resources.configuration.orientation` in the Accessibility service. Android configuration orientation is portrait/landscape, not the display's rotation value. Use the actual display rotation and keep it consistent across adapters.
4. `waitForStableScreen()` only waits for a 500 ms quiet window based on Accessibility events. A quiet screen does not prove an action succeeded. Use it only as one observation signal, not as the verification result.
5. `inputText()` calls `ACTION_SET_TEXT`; if it fails, it taps the field and returns failure without providing a reliable keyboard-input fallback. Ensure failure is explicit and never mark text entry successful without reading back the target value.
6. Validate that a target is visible, enabled, uniquely grounded, and current for the latest screen observation before interaction. Do not silently choose an arbitrary match when multiple nodes match.
7. Include current package/activity, timestamp, screen dimensions, rotation, density, service-connected status, root-available status, element count, and observation error code in diagnostics. Redact sensitive text before persistence/logging.

### 3.4 `ShizukuDeviceAdapter.kt` — P1, geometry and security

File: [ShizukuDeviceAdapter.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/device/adapter/ShizukuDeviceAdapter.kt)

**Confirmed findings:**

1. `observeScreen()` reports hard-coded `screenWidth = 1080`, `screenHeight = 2400`, `density = 2.0f`, `rotation = 0`. These values must never be assumed for the actual device.
2. `scroll()` uses fixed coordinates `(500, 1500)` and `(500, 500)`. This is not normalized to the current display and can hit the wrong area or be off-screen.
3. `resolveTargetCoordinates()` only resolves `UiTarget.bounds`. It does not use text/resource ID to find a node in the parsed XML. The orchestrator often sends only `UiTarget(text=...)`, so this adapter cannot resolve that target.
4. `launchTarget()` interpolates `packageName` into a `sh -c` command. `inputText()` interpolates user-provided text into a shell command and only escapes a small subset of characters. This is a command-injection risk. Do not send raw user-controlled strings through shell interpolation.
5. `waitForStableScreen()` currently returns `isShizukuAvailable()`, which checks Shizuku availability, not screen stability.
6. Shizuku permission request helper methods exist, but the current manifest shown in the repo does not register `ShizukuProvider`, and the app Gradle dependencies include `shizuku-api` but not the declared `shizuku-provider` alias. Binder/permission result listeners and lifecycle handling also need verification.

**Required correction:** Obtain real display metrics and rotation, resolve semantic targets against a fresh UI dump, validate bounds against the current screen fingerprint, and eliminate shell injection by using validated package IDs and argument-safe process invocation (no untrusted `sh -c` string). Add tests for spaces, quotes, `$()`, backticks, semicolons, Unicode, and Bangla input. Confirm exact Shizuku setup against its official versioned API before wiring provider/listeners.

### 3.5 `MobileRunBridgeAdapter.kt` — P1/P2, incomplete observation contract

File: [MobileRunBridgeAdapter.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/device/adapter/MobileRunBridgeAdapter.kt)

The HTTP bridge has a basic health check and action methods, but `observeScreen()` currently returns `ScreenObservation(emptyList(), ...)` even after receiving a response. It reads screen dimensions and package name but does not parse/retain returned UI elements. Thus it cannot provide semantic target discovery or meaningful post-action UI verification through this contract.

The remote endpoint is optional and should remain disabled until explicitly configured and health-checked. It must not replace Jarvix's planner, policy, memory, verification, or recovery layers. Keep the MIT-safe client boundary described by the integration plan; do not statically copy/link the AGPL-licensed companion app code into Jarvix.

### 3.6 `AppiumRemoteAdapter.kt` — P2, not implemented

File: [AppiumRemoteAdapter.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/device/adapter/AppiumRemoteAdapter.kt)

The current file is empty. The dependency catalog includes UiAutomator, and app Gradle places it under `androidTestImplementation`, which is appropriate for device instrumentation tests. Standard Appium server must remain an optional host/remote service; do not attempt to bundle the Node.js Appium server into this Android APK. Implement a W3C WebDriver HTTP client only if the user configures a reachable endpoint. The native standalone phone-control path must continue to work without a PC/Appium server.

### 3.7 `MainActivity.kt` — preserve implemented fixes; add correct conversation/voice flow

File: [MainActivity.kt](https://github.com/Ruhvi2026/Jarvix/blob/main/app/src/main/java/com/example/jarvix/MainActivity.kt)

**Already implemented in current code; do not regress:**

- Real `SpeechRecognizer` object is created when recognition is available.
- `RECORD_AUDIO` permission is requested.
- Recognition callbacks handle ready, speech start/end, results, partial results, and errors.
- `AIOrchestrator` is hoisted at `MainActivity` content scope instead of being scoped only to `ChatScreen`.
- Bottom navigation clears/replaces the current route instead of indefinitely appending duplicate tabs.
- Back navigation guards the root entry.

These points contradict stale sections in the old integration plan that still describe simulated voice, a ChatScreen-scoped ViewModel, and a growing Navigation 3 back stack.

**Remaining findings:**

1. Speech recognition results are sent directly to `orchestrator.submitTask()`, exactly like typed text. There is no conversation-vs-device-task route.
2. `RecognizerIntent` does not set an explicit language/locale strategy. Add user-selectable or detected locale support (at minimum Bengali India `bn-IN`, English India `en-IN`, and mixed-language handling where the provider supports it); do not claim Bengali support until tested on the actual installed recognition provider/device.
3. The project currently implements speech input, not a complete spoken conversation output. Add a `TextToSpeech`/voice-response abstraction only as a planned capability, with voice output optional and controllable.
4. `SettingsScreen()` is currently a basic `Core Settings` placeholder. Add device/permission/adapter diagnostics, language selection, autonomy mode, and memory controls in later phases.
5. The Chat UI currently has task logs/state, not conversational messages/assistant replies. Do not label it a functioning AI chat until a model provider is connected and responses are tested.

### 3.8 Memory implementation — P1, storage exists but integration is missing

Relevant files:

- `app/src/main/java/com/example/jarvix/data/database/MemoryDatabase.kt`
- `app/src/main/java/com/example/jarvix/data/dao/*`
- `app/src/main/java/com/example/jarvix/data/entity/*`
- `app/src/main/java/com/example/jarvix/data/datastore/SystemMemoryDataStore.kt`

**Current source state:**

- Room has Working, Episodic, Semantic, and Procedural entity/DAO layers.
- `MemoryDatabase` currently uses `exportSchema = true` and `room.schemaLocation` is configured in Gradle.
- DataStore currently stores theme, notification preference, and user name.

**Missing integration:**

- No `MemoryRepository` was found connecting these DAOs/DataStore to the orchestrator/workflow.
- No durable workflow run, plan step, checkpoint, task resume, or retrieval flow was found in the current orchestrator.
- The existing DataStore keys are system preferences, not a complete System Memory engine.
- Add versioned migrations and migration tests before changing schemas; never use destructive migration as a silent fix.

### 3.9 Tests and status claims — P1

Current visible test files include:

- `AIOrchestratorTest.kt`: three tests (success path for `tap Settings`, action failure, immediate cancellation).
- `ExampleUnitTest.kt`: trivial `2 + 2 = 4` test.
- `ExampleInstrumentedTest.kt`: package-name/context assertion.

The repository plan claims `4/4 tests passed` and physical-device verification. The visible sources do not contain enough evidence to independently validate the full MVP or the claim of zero crashes. In particular:

- No test covers `does this voice recognizer support Bengali`.
- No test asserts that an ordinary question causes zero device actions.
- No ExecutionRouter test covers empty-but-nonzero-size observation.
- No test covers adapter fallback side effects or duplicate execution.
- No mid-execution cancellation test exists.
- No Shizuku/Accessibility permission-denied matrix exists.
- No end-to-end UiAutomator test covers launch, semantic tap, text input, scroll, Back, and verification.
- No memory repository/persistence/restart test exists.

The current `.agent/plan.md` must not be used as proof of completion. Reconcile each status with actual test results and evidence.

---

## 4. Existing integration plan — review and reconciliation

Reviewed file: [JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md](https://github.com/Ruhvi2026/Jarvix/blob/main/JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md)

The integration plan has important architectural guardrails that should be retained:

- Do not rewrite the project from scratch.
- Do not claim completion without build/unit/device evidence.
- Keep one `DeviceController` contract and clean adapter boundaries.
- Native Accessibility is the standalone-phone path.
- Shizuku is optional and requires user-granted permission.
- Appium is a host/remote WebDriver service and UiAutomator is suitable for Android instrumentation tests.
- MobileRun remains an optional remote bridge; do not let it bypass Jarvix's planner/policy/verification/memory.
- No blind tap; no permission bypass; preserve existing features.
- Build, lint, unit tests, integration tests and actual device PoC are mandatory gates.

### Stale statements that must be corrected before implementation

| Old integration-plan statement | Current code found | Required handling |
|---|---|---|
| No Git repository | This is an existing GitHub repository with a `main` branch and initial commit | Remove stale claim; do not run `git init` over the existing project |
| No `DeviceController` / no ExecutionRouter | Both domain contracts and a device router exist | Extend/refactor in place; do not create duplicate interfaces |
| AIOrchestrator uses simulated delay and hard-coded `Tap(500,500)` | Current orchestrator performs an actual observe → keyword action → execute flow; no such delay/hard-coded tap in this file | Replace unsafe keyword/fallback logic; retain useful state/report structure |
| Accessibility only logs package/class and does not capture UI tree | Current service traverses `rootInActiveWindow` and captures UI nodes | Fix diagnostics/empty-root handling; do not revert to logging stub |
| Voice button is simulated | Current `SpeechRecognizer` and runtime permission flow exist | Preserve and improve locale/conversation routing; don't replace with a fake implementation |
| Navigation tabs append entries and Back can remove root | Current MainActivity clears/replaces routes and guards root | Preserve this correction and add regression tests |
| Orchestrator ViewModel is scoped inside ChatScreen | Current MainActivity hoists it and passes it into ChatScreen | Preserve activity-level scope; later consider durable service/repository for process-death tasks |
| Room `exportSchema=false` | Current MemoryDatabase sets `exportSchema=true` | Preserve; add migrations/tests |
| Dynamic `+` dependency versions | Current catalog uses pinned versions (e.g., adaptive and lifecycle versions are pinned) | Keep pinned versions; only change after compatibility/build evidence |
| Plan says Task 6–7 completed, 4/4 tests and device verified | Source test coverage is limited and no device logs/build evidence are in this repo snapshot | Mark unverified until fresh evidence is attached |

### Still-valid integration work

- Add accurate project docs (`README`, device profile, architecture, decisions, risk, privacy, test plan, phase reports).
- Wire MemoryRepository and persist workflow/task state.
- Add structured action results and richer diagnostics.
- Fix Shizuku provider/listener/lifecycle setup and test it on device.
- Implement MobileRun UI-tree parsing and endpoint contract validation.
- Keep Appium adapter optional and implement only the client side if configured.
- Add diagnostics UI, accessibility settings shortcut, Shizuku status, language controls and memory controls.
- Add meaningful unit, instrumentation and device tests.

---

## 5. Reconciliation with the Universal Autonomous AI Agent A-to-Z guide

The A-to-Z guide is the **product-level master requirement**. Preserve its model-agnostic, app-agnostic, task-agnostic direction. The current Jarvix code must not be reduced to a fixed command parser or a single sample automation flow.

### Non-negotiable product requirements to preserve

1. User gives a goal; Jarvix understands expected result, constraints, language and context.
2. Jarvix chooses capabilities dynamically; no hard-coded vendor/model/app workflow as the core architecture.
3. Observe before each action; validate the target against the latest screen; verify the outcome after each important action.
4. A missing/ambiguous target causes clarification or safe block, never a blind tap/back.
5. Long-running workflows persist checkpoints and support resume after process interruption where possible.
6. Failures are categorized; recovery is bounded and visible; unsupported work is never reported as success.
7. Both Controlled and Advanced Autonomous modes exist, with user-configured approval rules.
8. RSI may propose/test/version/rollback its own workflow/code changes, but must not disable safety, test, audit, permission or emergency-stop controls.
9. OS/app/account permissions and policies are never bypassed.
10. A feature is `COMPLETE` only after compile/build, relevant tests, device verification where required, failure/permission tests, logs and documentation.

### Required architecture boundary

Implement as a modular monolith first. Keep these modules as explicit interfaces/boundaries, even if early phases use simple implementations:

- Conversation Manager
- Intent & Context Engine
- Planner / Task Decomposer
- Capability Registry
- Autonomy Policy / Approval Gate
- Workflow Engine and durable task state
- Execution Router
- Android Device Controller
- Screen & Vision Observation
- Verification Engine
- Recovery Engine
- Memory Repository (Working/Episodic/Semantic/Procedural/System)
- Skill & Connector Manager
- Monitoring/Diagnostics
- RSI audit, proposal, sandbox, evaluation and rollback pipeline

Do not implement these as one giant `AIOrchestrator` function. The orchestrator coordinates typed interfaces and state transitions; it should not contain all model calls, keyword parsing, device selectors, memory persistence, or verification rules itself.

### Product phases to follow

Use the A-to-Z guide's milestone order: prove safe device control first, then add planning/autonomy layers. The current app UI can remain in place while the underlying modules are built incrementally.

---

## 6. Target architecture and data flow

### Input routing

```text
Typed text / Speech transcript
          |
          v
Conversation Manager (language, context, turn ID)
          |
          v
Intent & Context Engine
          |
          +-----------------------------+
          |                             |
          v                             v
Conversation Request             Device Task Request
          |                             |
          v                             v
LLM Provider Abstraction          Planner / Task Decomposer
          |                             |
          v                             v
Assistant response                Capability Registry
                                        |
                                        v
                                  Autonomy Policy
                                        |
                                approval if required
                                        |
                                        v
                                  Workflow Engine
                                        |
                                        v
                                  Execution Router
                                        |
                    +-------------------+-------------------+
                    |                   |                   |
                    v                   v                   v
               Android intents     Accessibility        Optional
               / supported APIs    controller            Shizuku / remote
                    |                   |                   |
                    +-------------------+-------------------+
                                        |
                                        v
                                  Screen Observation
                                        |
                                        v
                                  Verification Engine
                                        |
                           +------------+-------------+
                           |                          |
                           v                          v
                        Continue                 Recovery / Block
                           |                          |
                           +-------------+------------+
                                         |
                                         v
                                Memory / Audit Logs
```

### Typed input routing requirements

- A question such as `Does this voice recognizer support Bengali?` must route to conversation, never to the device controller.
- A direct device goal such as `Open Settings` must route to device planning.
- A language-specific instruction such as `সেটিংস খোলো` must be understood by the intent layer after language normalization/LLM parsing; it must not be silently mapped to a default action.
- An ambiguous instruction must ask a targeted clarification or show a safe `NEEDS_CLARIFICATION` state.
- If no LLM/provider is configured, normal chat must return a clear `CONVERSATION_PROVIDER_UNAVAILABLE` message; it must not execute a phone action as a substitute.
- Typed and voice input must enter the same conversation/intent pipeline after speech-to-text. Do not make voice input bypass intent validation.

### LLM/model provider boundary

Define a provider-neutral interface with structured request/response schemas. Provider selection, API key storage and fallback are separate configuration concerns. Do not hard-code one model/vendor in core Jarvix. Validate model output against schemas before it can create a workflow step. The model cannot directly call device adapters; it proposes a plan that passes capability, permission, risk and policy gates.

---

## 7. Required implementation sequence and acceptance gates

Do not attempt a one-shot rewrite. Work one phase at a time, preserve existing working code, report results, and stop at the phase boundary. Run relevant tests after each task. The next phase must not begin until its exit criteria pass and the phase report is written.

### Phase 0 — Baseline, repository truth and device diagnostics

**Tasks**

1. Confirm the checked-out source commit and the APK installed on the phone correspond. Add build metadata (version, Git SHA, build timestamp) to a diagnostics screen or build config.
2. Record actual phone manufacturer/model, Android version/API, screen resolution, density, display rotation, RAM/storage, battery optimization/background constraints. Do not guess these values from a screenshot.
3. Capture `adb devices`, `adb shell getprop`, `adb shell wm size`, `adb shell wm density`, `adb shell dumpsys accessibility`, and relevant `logcat` evidence on the real phone, with secrets/sensitive data redacted.
4. Run baseline commands in Android Studio terminal: `./gradlew testDebugUnitTest`, `./gradlew lintDebug`, `./gradlew assembleDebug`. Record exact result/output; do not claim they ran if they did not.
5. Create/update README, `docs/DEVICE_PROFILE.md`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`, `docs/RISK_REGISTER.md`, `docs/SECURITY_PRIVACY.md`, `docs/TEST_PLAN.md`, `docs/PHASE_REPORTS/`.
6. Update `.agent/plan.md` using evidence-based statuses (`COMPLETE`, `PARTIAL`, `BLOCKED`, `NOT VERIFIED`).
7. Add a temporary safe guard: unknown intents and conversation questions must never call a device action. This guard is a bug fix, not a replacement for the full planner.

**Acceptance criteria**

- Source SHA ↔ installed APK identity is known.
- Device profile and permission/service diagnostics are recorded from the actual phone.
- Baseline build/test/lint status is recorded truthfully.
- Unknown text cannot trigger Tap/Back/Scroll/Launch.
- No existing navigation, accessibility, memory, voice-input or device-control feature is deleted.

### Phase 1 — Device-control proof of concept (before full AI autonomy)

**Tasks**

1. Validate Accessibility service connection independently of `getActiveAdapter()` fallback naming.
2. Observe Jarvix screen and one unrelated app screen; capture actual element count and package/activity.
3. Launch one harmless app using a real package identifier discovered from the installed app inventory.
4. Tap one known visible semantic UI element using text/resource ID and current bounds.
5. Input harmless test text into a test field and read it back.
6. Perform one scroll/swipe and one explicit Back action.
7. Confirm action result and expected postcondition after every action.
8. Verify permission denied, Accessibility disabled, root unavailable, target missing, and unsupported screen states.
9. Use UiAutomator instrumentation tests where applicable; the test must run via ADB/Android Studio on a connected device/emulator.

**Acceptance criteria**

- Device actions work repeatedly on the actual target phone.
- No blind tap or default Back occurs.
- UI observation and post-action evidence are logged.
- Permission/error paths are honest and actionable.
- The installed APK and source SHA match.

### Phase 2 — Generic DeviceController, observation and adapter routing

**Tasks**

1. Keep one `DeviceController` contract; do not create a duplicate interface.
2. Normalize `ScreenObservation` (dimensions, density, true display rotation, package/activity, timestamp, source adapter, screen fingerprint/version, element list, error state).
3. Add `UiTarget` grounding with selector, confidence, bounds, clickable/enabled state, observation ID, and ambiguity handling.
4. Fix `ExecutionRouter.observeScreen()` so empty hierarchy is not accepted just because width is non-zero.
5. Differentiate configured, installed, permission-granted, connected, observed, and successfully executed adapters.
6. Do not fall back to another adapter after an uncertain side effect until the screen is re-observed and idempotency/postcondition is checked.
7. Fix Shizuku real metrics, permission lifecycle/provider setup, target lookup, and shell command safety.
8. Keep MobileRun optional; parse and validate full observation element data instead of returning empty elements.
9. Keep Appium optional/remote. Keep UiAutomator in `androidTest`; never bundle Appium server in the APK.
10. Implement route diagnostics that explain why each adapter was skipped or selected.

**Acceptance criteria**

- Adapter selection and failure reason are reproducible.
- Text targets can be resolved by every adapter that claims semantic support.
- Device geometry is measured, not hard-coded.
- No duplicate action after ambiguous failure.
- Local Accessibility control works without Shizuku, MobileRun, Appium, or a PC.

### Phase 3 — Conversation, language and intent/planner foundation

**Tasks**

1. Add `ConversationManager`, `IntentContextEngine`, `LLMProvider` interface and provider-neutral structured schemas.
2. Separate conversational Q&A from device-task intent.
3. Add language detection/normalization for Bengali, English, Banglish and mixed input.
4. Build `TaskPlan` and `PlanStep` schema with expected result, capability needs, risk, preconditions, verification rule, retry policy, approval gate and stop condition.
5. Validate all model output. An invalid or uncertain plan must not reach device execution.
6. Add clarification behavior for ambiguous requests.
7. Do not claim the agent can answer questions until an actual provider call and response path is implemented/tested.
8. When no provider is configured, show a clear error and retain the text; do not turn a question into a phone command.

**Acceptance criteria**

The following all route correctly and are tested:

- `Hello Jarvix` → conversational response, zero device calls.
- `Does this voice recognizer support Bengali?` → conversational answer/provider unavailable notice, zero device calls.
- `বাংলায় তুমি কী কী করতে পারো?` → conversation route, zero device calls.
- `সেটিংস খোলো` → device-task route only after intent classification and planning.
- `Open Settings` → valid task plan with package resolution, not raw display label passed as package ID.
- `go back` / `don't go back` / `what does back mean?` are distinguished by intent, not substring matching.

### Phase 4 — Workflow engine, verification, recovery and safe execution

**Tasks**

1. Implement state machine: `CREATED → UNDERSTANDING → PLANNING → WAITING_APPROVAL → RUNNING → VERIFYING → RECOVERING → COMPLETED / PARTIAL / FAILED / CANCELLED`.
2. Execute one step at a time: observe → validate precondition → policy/permission check → execute → observe → verify postcondition → checkpoint.
3. Implement retry budgets, timeouts, backoff, idempotency keys and duplicate-action prevention.
4. Support pause/resume/cancel/emergency stop. Cancellation must remain `CANCELLED` and not be converted to `FAILED`.
5. Preserve completed checkpoints after failures and app/process restart.
6. `COMPLETED` is permitted only when every required postcondition passes. Otherwise use `PARTIAL`, `BLOCKED` or `FAILED` with evidence.
7. Implement approval gates for external/public/destructive/high-impact actions.

**Acceptance criteria**

- A tapped button is not itself proof of task completion.
- A failed/uncertain action is not blindly re-executed through another adapter.
- Screen change invalidates old bounds/selectors.
- Mid-flight cancellation test passes.
- App restart resumes or safely reports the interrupted task state.

### Phase 5 — App discovery, capability registry and skills

Implement the A-to-Z guide's dynamic app/capability discovery and skill lifecycle: discover → describe → check capabilities → check permissions → validate → test → register → monitor → update/disable/rollback. Do not hard-code apps into the core planner. An untested skill cannot be registered as production-ready.

### Phase 6 — Memory and personalization

**Tasks**

1. Build a `MemoryRepository` around existing Room DAOs and DataStore.
2. Connect Working, Episodic, Semantic, Procedural and System memory to conversation/workflow state.
3. Persist task plan, step results, checkpoints, user preferences and verified facts with provenance.
4. Add retrieval, conflict resolution, retention, export/delete controls and sensitive-data redaction.
5. Add schema migration and process-death/resume tests. Do not use destructive migration as a shortcut.

**Acceptance criteria**

- A completed workflow can be retrieved and reused with confidence/provenance.
- A task survives process restart where the design promises resume.
- Credentials/tokens/raw sensitive screen content are not stored in ordinary memory/logs.

### Phase 7 — Voice and conversational control

1. Route recognized voice transcript through the same Conversation/Intent pipeline as typed text.
2. Add explicit language selection/detection and provider capability checks for `bn-IN`, `en-IN`, and mixed input.
3. Test actual speech recognizer output on the user's phone; distinguish recognizer capability from Jarvix's language understanding.
4. Handle unavailable language, permission denial, recognizer errors, noise, timeout and cancellation with text fallback.
5. Add optional TextToSpeech/voice response abstraction; allow mute/stop and avoid interrupting the user.
6. Support follow-up context, pause/resume/cancel voice commands after correct intent classification.

### Phase 8 — Multimodal tasks and media handling

Add document/image/audio/video import, inspection, transformation handoff, artifact storage/references, format validation, progress, cancellation, output integrity verification and cleanup as generic capabilities. No single media app/provider should define the core workflow.

### Phase 9 — RSI foundation

Collect task success/failure, retries, verification mismatches, user corrections, skill reliability, latency, resource use, crashes, test coverage and dependency risks. RSI must propose evidenced improvements rather than claiming self-improvement from unverified outcomes.

### Phase 10 — Controlled and Advanced autonomy

Implement separate operating modes, per-task overrides, action budgets, approval policies, allowed categories, emergency stop and audit trail. Advanced mode must not bypass OS/app/account policy or explicit confirmation for high-impact actions.

### Phase 11 — RSI self-code modification and rollback

Keep runtime and RSI development workspace separate. Changes go to a branch/worktree, run in isolated build/test/benchmark environment, are versioned, and only promote under configured policy. Preserve last-known-good release and immutable audit logs. RSI must not disable tests, audit, recovery or emergency stop.

### Phase 12 — Reliability, security and privacy

Test network loss, app crash/relaunch, rotation, permission revoke, reboot, background limits, UI changes, slow responses, duplicate execution, partial output recovery, long-running resume, prompt injection, sensitive screen redaction, secrets handling, connector isolation and emergency stop.

### Phase 13 — Release readiness

Build variants, permission onboarding, diagnostics, compatibility matrix, crash reporting, update/rollback, documentation, privacy disclosures, known limitations, backup/restore and final acceptance suite.

---

## 8. Mandatory regression test matrix

The Android Studio agent must add deterministic tests before claiming a fix.

### Intent/conversation routing

| Test ID | Input | Expected route | Device action calls |
|---|---|---|---:|
| INT-001 | `does this voice recognizer support Bengali` | Conversation | 0 |
| INT-002 | `Hello Jarvix` | Conversation | 0 |
| INT-003 | `বাংলায় আমাকে সাহায্য করো` | Conversation or clarification | 0 |
| INT-004 | `সেটিংস খোলো` | Device task after language-aware parse | Only planned calls |
| INT-005 | `Open Settings` | Device task with package resolution | Only planned calls |
| INT-006 | `what does back mean?` | Conversation | 0 |
| INT-007 | `don't go back` | Not PressBack; clarify/interpret negation | 0 until valid plan |
| INT-008 | Empty/whitespace input | Validation error | 0 |
| INT-009 | Provider unavailable + question | Clear provider-unavailable response | 0 |

### Observation and routing

| Test ID | Condition | Expected result |
|---|---|---|
| OBS-001 | `rootInActiveWindow == null` | `NO_OBSERVATION`; no Tap/Back |
| OBS-002 | 0 elements, display width > 0 | Observation is insufficient for semantic interaction; try configured alternate route or block |
| OBS-003 | Accessibility disabled | Clear permission/connection diagnostic; do not label it active |
| OBS-004 | Accessibility connected, target app hierarchy available | UI elements include current package and bounds |
| OBS-005 | Screen rotates | Actual rotation/dimensions change; old bounds invalidated |
| OBS-006 | Multiple matching targets | `AMBIGUOUS_TARGET`; ask or use a validated disambiguation rule |
| OBS-007 | Target disabled/not visible | No action; structured failure |

### Action, verification and recovery

| Test ID | Condition | Expected result |
|---|---|---|
| ACT-001 | Visible semantic tap succeeds | Exactly one action, then postcondition verification |
| ACT-002 | Tap reports failure after UI changed | Re-observe before any fallback; no duplicate action |
| ACT-003 | Tap reports failure and UI unchanged | Bounded retry only if retry policy says safe |
| ACT-004 | Text entry succeeds | Read back target value before marking verified |
| ACT-005 | Text entry fails | Explicit failure; no false success |
| ACT-006 | Back explicitly requested | Exactly one Back action and observed navigation result |
| ACT-007 | Unknown text | No device adapter call |
| ACT-008 | `waitForStableScreen == false` | Do not mark complete |
| ACT-009 | Postcondition mismatch | `RECOVERING`, `PARTIAL` or `FAILED`, never `COMPLETED` |
| ACT-010 | Cancel during suspended action | Final state remains `CANCELLED` |
| ACT-011 | Side-effect action retried | Idempotency/postcondition check prevents duplicate send/publish/submit |

### Adapter and security tests

- Accessibility service disconnected, connected, interrupted and reconnected.
- Shizuku absent, not running, permission denied, permission granted, binder lost/recovered.
- MobileRun endpoint unset, unreachable, malformed response, missing fields, stale response, valid UI tree.
- Appium endpoint unset/unreachable/invalid session/valid session; Appium server remains external.
- Shizuku real screen metrics across portrait/landscape and display sizes.
- Shell input tests with `;`, `&&`, `$()`, backticks, quotes, backslashes, spaces, Unicode and Bangla. No command execution other than intended action.
- Package identifier validation and app-label resolution tests.

### Memory and lifecycle tests

- Working/Episodic/Semantic/Procedural/System memory repository CRUD.
- Task checkpoint written before continuation.
- Process death then restore/resume.
- Schema migration from previous Room version.
- Export/delete/retention and sensitive-data redaction.

---

## 9. Test and build commands required in Android Studio

Run from the project root (use the OS-appropriate Gradle wrapper command):

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew connectedDebugAndroidTest
```

For the actual phone, capture and attach evidence for:

```bash
adb devices
adb shell getprop ro.product.manufacturer
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell wm size
adb shell wm density
adb shell dumpsys accessibility
adb logcat -d -s JarvixAccessibility AIOrchestrator ExecutionRouter
```

Use the app's package ID from the current build for `adb shell dumpsys package com.example.jarvix` and install/launch commands. Do not assume the screenshot's APK is built from the reviewed commit; compare the build SHA/version in diagnostics.

**Evidence rules:**

- Paste command, exit code, and relevant output into the phase report.
- Distinguish unit tests, instrumentation tests, emulator tests, and physical-device tests.
- If no device is connected, mark the device test `BLOCKED` or `NOT VERIFIED`.
- Do not invent test results, screen element counts, model responses or phone specifications.

---

## 10. Coding-agent execution prompt (copy this entire section into Android Studio)

You are the senior Android/Kotlin engineer responsible for fixing and completing the existing Jarvix project. Read this entire file and the repository's existing `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md` before modifying code. Treat the A-to-Z guide as the master product specification and this report as the current code/screenshot diagnosis.

**Do not rewrite the project from scratch. Do not delete, rename, stub out, or replace existing features merely to make a build pass. Do not change the product into a fixed app-specific automation demo.** Preserve Jetpack Compose UI, Navigation 3, current AccessibilityService implementation, Shizuku adapter, MobileRun bridge boundary, Room entities/DAOs, DataStore, existing voice input, app icon/resources, and tests. Extend/refactor them behind clean interfaces. Do not create duplicate `DeviceController`, `ExecutionRouter`, `ScreenObservation`, or memory contracts.

### Required working method

1. Inspect the checked-out repository and every source/configuration file relevant to the current task. Compare actual source against this report; do not trust stale status labels.
2. Confirm branch and commit SHA. Confirm whether the installed debug APK corresponds to this source SHA.
3. Run baseline build/tests/lint before editing and record exact failures/results.
4. Create a small, phase-specific change plan listing files, dependencies, platform/permission impact, tests, risks and rollback point.
5. Implement incrementally. Keep app-agnostic/model-agnostic/task-agnostic architecture. Use provider-neutral model interfaces and typed task schemas.
6. Add or update deterministic tests in the same phase as each behavior change.
7. Build, run unit tests, lint and relevant instrumentation/device tests. Fix regressions before continuing.
8. Update `.agent/plan.md`, docs, changelog and `docs/PHASE_REPORTS/` with evidence-based statuses.
9. Stop at every phase boundary. Do not start the next phase until the phase report is complete and reviewed/approved by the project owner.
10. Never report `COMPLETE` unless the applicable exit criteria and evidence are present. Use `PARTIAL`, `BLOCKED`, or `NOT VERIFIED` honestly.

### Immediate fix order

**First:** Fix the P0 conversational/device-intent routing bug. A question or greeting must never cause Tap, Back, Scroll or Launch. Remove the dangerous unknown-intent fallback. If no conversational provider is configured, show a clear provider-unavailable state and do nothing on the device.

**Second:** Fix observation handling. An empty UI tree is not a usable semantic observation just because screen width is positive. Report why observation failed, try only genuinely available/configured alternatives, and safely block if no route can observe the target.

**Third:** Fix action safety and verification. Never repeat a potentially side-effecting action through another adapter after an ambiguous failure without re-observation/idempotency. Never mark a task complete based only on action dispatch or screen quiet time; verify the plan's postcondition.

**Fourth:** Fix Shizuku metrics, target grounding, lifecycle/provider setup and shell injection risks. No hard-coded `1080x2400`, density `2.0`, or fixed `500/1500` gesture coordinates.

**Fifth:** Add full regression tests for the screenshot input and the test matrix in this report. Test mid-flight cancellation and false-success prevention.

### Critical behavior contract

- Unknown message → conversation/clarification/unsupported result, zero device actions.
- Conversation question → LLM/provider response or clear provider-unavailable response, zero device actions.
- Valid device task → structured intent and plan, capability/permission checks, observe, grounded action, re-observe, postcondition verification, checkpoint.
- Missing observation/ambiguous target/permission denial → blocked with reason; never blind action.
- Only a verified expected result may become `COMPLETED`.
- High-impact external actions require the configured approval gate.
- User can always pause/cancel/stop.

### Preserve the complete A-to-Z product scope

Continue through all product phases: device-control PoC; generic controller; conversation/intent/planner; workflow/verification/recovery; capability registry and dynamic skills; five-tier memory; Bengali/English/Banglish voice and optional voice response; multimodal media; RSI monitoring and proposals; Controlled/Advanced autonomy; isolated self-code modification with tests and rollback; security/privacy; release readiness. Do not mark later modules complete simply because interfaces or placeholder files exist.

### Mandatory phase report template

```text
Phase:
Status: COMPLETE / PARTIAL / BLOCKED / NOT VERIFIED
Repository branch + base SHA:
Installed APK version + SHA (if known):
Goal:
Files inspected:
Files changed:
Features preserved:
Implementation summary:
Build command + exit code:
Unit tests + passed/failed:
Instrumentation tests + passed/failed:
Physical device/emulator tested:
Device profile evidence:
Permissions tested:
Screenshot/log evidence:
Known limitations:
Security/privacy risks:
Regression risks:
Rollback commit/branch:
Next phase proposal:
```

Start with **Phase 0 baseline and P0 safety guard only**. Do not implement all future features in one unreviewed change. Once Phase 0 report is ready, stop and request review before Phase 1.

---

## 11. Current audit status — what is and is not verified

| Area | Audit status | Evidence boundary |
|---|---|---|
| Repository discovery | VERIFIED | GitHub repository, `main` branch, commit SHA inspected |
| AIOrchestrator default fallback bug | VERIFIED at source level | Current code branch matches screenshot input/empty observation path |
| Screenshot sequence | VERIFIED visually | Screenshot shows question → 0 elements → PressBack → failed action |
| Static control-flow simulation | COMPLETED | Logic translation predicts PressBack for the screenshot text with empty element list |
| Kotlin compilation | NOT VERIFIED | No Gradle build run in Android Studio environment |
| Unit test execution | NOT VERIFIED | Test source inspected; no current test run evidence |
| Android Emulator simulation | NOT RUN | Emulator not connected to this session |
| Physical phone/ADB verification | NOT RUN | No ADB/device session available |
| Installed APK commit identity | UNKNOWN | Current app UI does not display build SHA |
| Bengali speech recognition | NOT VERIFIED | Locale not explicitly configured; provider/device behavior must be tested |
| Memory persistence wiring | NOT IMPLEMENTED / NOT FOUND | DAOs and database exist; orchestrator repository wiring not found |
| Appium adapter | NOT IMPLEMENTED | Adapter source file is empty |
| MobileRun screen UI tree parsing | INCOMPLETE | Current observation response returns an empty element list |
| Full A-to-Z agent | NOT IMPLEMENTED | Master guide defines scope; most advanced modules remain roadmap requirements |

## 12. Final recommendation

Do not merely patch `PressBack` to a different default action. That would hide the symptom while preserving the architectural defect. The correct fix is to separate conversation from device automation, remove unsafe default device actions, make observation and adapter availability truthful, and require postcondition verification. Then prove the native device-control foundation on the user's phone before layering the full model-agnostic planner, workflow, memory, skills and RSI system.

**The user's screenshot is strong evidence of the current orchestration bug. It is not evidence that Bengali speech recognition itself failed.** The transcript/text reached the orchestrator; the code then chose the wrong execution path. Bengali voice support still needs a separate on-device test.

## 13. Note about the separately mentioned Markdown attachment

The repository's `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md` was retrieved and reviewed in full. The separate Markdown file the user mentioned for implementation was not exposed in the current message with a readable filename/content reference during this audit. Therefore, the A-to-Z/product-scope section above is based on the project brief and requirements already available in the conversation and repository plan; it must **not** be treated as a line-by-line validation of that separate attachment. Before implementation, attach or identify that exact Markdown file in Android Studio and have the coding agent compare it against this report, preserving any additional requirements that are not duplicated here.

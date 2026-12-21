# JarviX — Audit Remediation & Tool Integration Specification / Prompt

> **How to use in Android Studio:**  
> Open this file in Android Studio or reference it directly in your coding agent prompt (e.g., `"Follow @JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md step-by-step. Start with Step 0 and Step 1; verify build, tests, and device PoC before moving forward."`).  
> **Important:** Do **not** rewrite the project from scratch, and do **not** declare any feature `COMPLETED` without passing real unit/device verification.

---

## Prompt for the Android Studio Coding Agent

You are working on the existing **JarviX** Android project (`com.example.jarvix`).  
Before editing any code, **inspect the entire repository**, read this specification in full, and compare every requirement against the actual files on disk.

### 1. True Current Baseline (Verified Audit Findings — Do Not Assume Otherwise)

Do **not** treat simulated stubs as real subsystems. The current project has:
- **Working build skeleton:** Jetpack Compose + Material 3 dark theme (`Theme.kt`, `Color.kt`), Navigation 3 (`MainActivity.kt`), Room entities/DAOs + `MemoryDatabase` (`data/`), `SystemMemoryDataStore`, `JarvixAccessibilityService`, and `AIOrchestrator`.
- **Critical issues that MUST be fixed:**
  1. **No Git & missing Phase 0 docs:** No `.git` repository, no `README.md`, and no `docs/` (`DEVICE_PROFILE.md`, `ARCHITECTURE_DECISIONS.md`, `RISK_REGISTER.md`, `TEST_PLAN.md`, `SECURITY_PRIVACY.md`, `PHASE_REPORTS/`).
  2. **Simulated `AIOrchestrator` (`orchestrator/AIOrchestrator.kt`):**
     - `submitTask()` fakes `PLANNING -> EXECUTING -> OBSERVING -> VERIFYING -> COMPLETED` with `delay(1000)` and dispatches a blind hardcoded `AccessibilityCommand.Tap(500f, 500f)` with zero observation or post-action verification.
     - `AccessibilityCommandBus` (`SharedFlow`) is fire-and-forget; it never checks whether `JarvixAccessibilityService` is connected or whether a gesture succeeded/cancelled.
     - Calling `submitTask()` concurrently causes a state race condition (previous job is not cancelled or queued).
     - `ExecutionState.ERROR` is defined but never used.
  3. **Incomplete `JarvixAccessibilityService.kt`:**
     - `onAccessibilityEvent()` only logs `className` and `packageName`; it does not build a `ScreenObservation` tree (text, viewId, role, bounds, clickable/editable/scrollable state) and does not call `recycle()` safely on obtained nodes where required on older APIs.
     - `onServiceConnected()` launches a new collector in `serviceScope` without cancelling any prior collector job on reconnect.
     - Missing `DeviceController` abstraction and actions (`getDeviceInfo`, `observeScreen`, `launchTarget`, `longPress`, `inputText`, `scroll`, `pressBack`, `waitForStableScreen`, coordinate normalization).
  4. **Unwired Memory & Persistence:**
     - `MemoryDatabase` and `SystemMemoryDataStore` are never instantiated or connected to `AIOrchestrator` or `MainActivity`.
     - `MemoryDatabase` sets `exportSchema = false`, preventing versioned schema migration verification.
     - `AndroidManifest.xml` has `android:allowBackup="true"` while `backup_rules.xml` and `data_extraction_rules.xml` are empty (commented-out) templates.
  5. **UI, Navigation & Voice Bugs (`MainActivity.kt`, `Theme.kt`):**
     - Voice button toggles a fake `"Listening... (Simulated Voice)"` / `"Simulated voice command"` stub with no real `RECORD_AUDIO` permission or `SpeechRecognizer` contract.
     - Bottom bar `Chat` and `Settings` tabs call `backStack.add(...)` repeatedly, growing the back stack on tab switches; `onBack` calls `backStack.removeLastOrNull()` without guarding the root entry.
     - `AIOrchestrator` is scoped inside `ChatScreen` (`viewModel()`), so navigating away can destroy active task state.
     - `DashboardScreen` and `SettingsScreen` lack device diagnostics, Accessibility/Shizuku permission status, and System Settings launch controls.
     - `FuturisticLightColorScheme` in `Theme.kt` is dead code (`else -> FuturisticDarkColorScheme`).
  6. **Build, Dependencies & Lint Issues (`libs.versions.toml`, `app/build.gradle.kts`, `res/`):**
     - Unused dependencies bloated the APK (`CameraX`, `play-services-location`, `retrofit`, `moshi-kotlin`, `okhttp`, `coil-compose`, `accompanist-permissions`, `compose-adaptive`, `kotlinx-serialization-core`). Prune what is not needed in the current phase or wire them only when their module is implemented.
     - Dynamic `+` versions (`adaptive = "1.3.+"`, `adaptiveLayout = "1.3.+"`, `adaptiveNavigation3 = "1.3.+"`, `lifecycleViewmodelNavigation3 = "2.11.+"`) hurt reproducible builds and RSI rollback.
     - Lint warnings: redundant `android:label="@string/app_name"` on `MainActivity` in `AndroidManifest.xml`, unused colors in `colors.xml`, unused `res/drawable/placeholder.png` in densityless `drawable/`.
     - `app/src/main/keepRules/rules.keep` is empty while `release` enables optimization.
  7. **Zero Real Tests & Unverified Device Execution:**
     - Only default `ExampleUnitTest` (`2 + 2 = 4`) and `ExampleInstrumentedTest` exist; `.agent/plan.md` inaccurately marks Tasks 2–4 as `COMPLETED`/`verified` while `Task_5_RunAndVerify` is `BLOCKED` (no connected device/emulator).

---

### 2. Architecture & Integration Rules for the Three Requested Tools

Integrate **Shizuku**, **Appium + UiAutomator2**, and **MobileRun** **strictly according to Android platform reality, license safety, and clean adapter boundaries** — do **not** embed incompatible desktop/server runtimes inside the Android APK.

#### A. Unified `DeviceController` & `ExecutionRouter` (Zero Duplication)
Define a single domain contract (`DeviceController` + `ScreenObservation`, `UiElement`, `UiTarget`, `ActionRequest`, `ActionResult`, `VerificationResult`, `ErrorCode`):
- Route priority in `ExecutionRouter`:
  1. Official Android intent / supported API
  2. Native `AccessibilityDeviceAdapter` (in-process `JarvixAccessibilityService`: semantic UI tree + `GestureDescription`)
  3. `ShizukuDeviceAdapter` (when Shizuku is installed, active, and user-granted — for elevated system APIs / fallback control)
  4. Optional external host/companion bridges (`MobileRunBridgeAdapter` or `AppiumRemoteAdapter`) **only** when explicitly configured and reachable
  5. Safe `BLOCKED` / `PERMISSION_NOT_GRANTED` / manual handoff (never blind tap, never bypass OS permissions)
- **Rule:** Never execute the same step through multiple tools in parallel or duplicate gesture implementations across adapters. Each adapter has one clear responsibility.

#### B. Shizuku (Native On-Device Integration)
- **Dependency & License:** `dev.rikka.shizuku:api:13.1.5` and `dev.rikka.shizuku:provider:13.1.5` (**MIT License** — verify Maven Central compatibility with `compileSdk`/`targetSdk`).
- **Scope:** Use strictly for optional system-level Android capabilities that ordinary apps lack (e.g., package/activity inspection, `UserService` system commands/APIs when `Shizuku.pingBinder()` is true and user granted permission).
- **Manifest & Lifecycle:** Register `ShizukuProvider` in `AndroidManifest.xml`, handle `RequestPermissionResultListener` + `BinderReceivedListener`/`BinderDeadListener`, and degrade gracefully to `AccessibilityDeviceAdapter` or `PERMISSION_NOT_GRANTED` when Shizuku is unavailable.
- **Boundary:** Never attempt to auto-enable Shizuku or bypass Wireless Debugging / user approval.

#### C. Appium + UiAutomator2 (Correct Boundary — No Node.js Server in APK)
- **Architectural Reality:** Standard Appium is a **Node.js WebDriver server** running on a host PC over **ADB**, and `appium-uiautomator2-server` runs via ADB instrumentation (`am instrument`). You **cannot** embed the Appium Node.js server natively inside an unrooted standalone Android APK.
- **How to Integrate Correctly:**
  1. **On-device automated UI control (standalone phone, no PC):** Handled natively by `JarvixAccessibilityService` (`AccessibilityNodeInfo` + `GestureDescription`) and `ShizukuDeviceAdapter` behind `DeviceController`.
  2. **On-device instrumentation & E2E verification (`androidTest`):** Add `androidx.test.uiautomator:uiautomator` strictly as an `androidTestImplementation` dependency for real multi-app E2E test suites executed via ADB/Android Studio.
  3. **Optional External Appium/UiAutomator2 Remote Adapter:** If remote/PC-tethered WebDriver execution is configured, implement an isolated `AppiumRemoteAdapter` (using standard W3C WebDriver HTTP client calls via OkHttp to a user-configured endpoint, disabled by default) behind `DeviceController` — **never** bundle Node.js binaries or fake local Appium servers inside the APK.

#### D. MobileRun (Correct Boundary & License Isolation)
- **Architectural & License Reality:** `droidrun/mobilerun` (MIT) is a Python/CLI agent runtime, while `droidrun/mobilerun-portal` is an Android companion app licensed under **AGPL-3.0**.
- **How to Integrate Correctly:**
  1. **License rule:** Do **not** copy or statically link AGPL-3.0 `mobilerun-portal` source code into the JarviX APK (doing so would impose AGPL-3.0 copyleft obligations on the entire app).
  2. **Integration pattern:** Implement a lightweight, **optional** `MobileRunBridgeAdapter` (client-side HTTP/WebSocket/JSON contract) that can either:
     - send/receive natural-language task goals or UI-tree snapshots to an external/self-hosted MobileRun agent endpoint when configured by the user, OR
     - expose a clean `TaskExecutionAdapter` interface compatible with JarviX's `AIOrchestrator` / `ExecutionRouter` without replacing JarviX's own `Planner`, `WorkflowEngine`, `MemoryEngine`, `AutonomyPolicy`, or `RSI` layer.
  3. **No duplication:** Do not let MobileRun bypass JarviX's `VerificationEngine`, `AutonomyPolicy` approval gates, or `MemoryRepository`.

---

### 3. Step-by-Step Execution Plan (Follow in Order — Do Not Skip Gates)

#### Phase A — Audit Report, Git Baseline, Docs & Dependency Hygiene
1. Initialize Git (`git init`) and make an untouched baseline commit (excluding `build/`, `.gradle/`, `local.properties`).
2. Write the required project documentation under `docs/`:
   - `DEVICE_PROFILE.md` (template + real device specs when connected)
   - `ARCHITECTURE.md` & `INTEGRATION_PLAN.md` (how `DeviceController`, `Accessibility`, `Shizuku`, external `MobileRun` bridge, and `UiAutomator2` `androidTest`/remote adapter fit without duplication)
   - `DECISIONS.md` (ADRs covering Shizuku MIT, MobileRun AGPL-3.0 isolation, Appium host vs on-device split, Room schema export)
   - `RISK_REGISTER.md` & `SECURITY_PRIVACY.md` (Accessibility/Shizuku permissions, redaction, prompt injection defense, backup exclusions)
   - `TEST_PLAN.md` & `README.md`
3. Update `.agent/plan.md` to accurately reflect real statuses (`PARTIAL` / `NOT VERIFIED`) instead of false `COMPLETED`.
4. Fix dependency & manifest hygiene:
   - Replace dynamic `+` versions in `gradle/libs.versions.toml` with pinned stable versions.
   - Remove unused heavy libraries not needed for Phase 1–2 (or document exact module usage).
   - Remove redundant `android:label` on `MainActivity` in `AndroidManifest.xml`.
   - Remove unused template resources (`colors.xml` template colors, `res/drawable/placeholder.png`) so `lintDebug` passes with minimal/zero warnings.
   - Configure `backup_rules.xml` and `data_extraction_rules.xml` so sensitive Room/DataStore files are excluded from unencrypted cloud backups.

#### Phase B — Fix Core Bugs & Build Real Phase 1–2 `DeviceController`
1. Create domain models & contracts (`domain/model/` & `device/controller/`):
   - `ActionResult` (with `status`, `ErrorCode`, `retryable`, `evidenceRefs`, `traceId`)
   - `ScreenObservation`, `UiElement`, `UiTarget`, `DeviceInfo`
   - `DeviceController` interface + `ExecutionRouter`
2. Fix `JarvixAccessibilityService`:
   - Implement safe `ScreenObservation` UI tree capture (`rootInActiveWindow` traversal extracting text, contentDescription, viewIdResourceName, className, bounds, clickable/editable/scrollable flags, screen dimensions/density/rotation).
   - Implement real semantic `tap(UiTarget)`, `longPress(UiTarget)`, `inputText(text, target)`, `swipe`, `scroll`, `pressBack`, `launchTarget`, and `waitForStableScreen`.
   - Eliminate blind coordinate assumptions (`Tap(500f, 500f)`); require confidence/bounds validation against current screen fingerprint/version.
   - Return structured `ActionResult` via request/response channel (`CompletableDeferred`) instead of fire-and-forget `SharedFlow`.
   - Cancel prior command-collection job on reconnect and handle `AccessibilityNodeInfo` cleanup safely.
3. Add `ShizukuDeviceAdapter`:
   - Integrate `dev.rikka.shizuku:api` & `provider` behind `DeviceController`.
   - Handle `Shizuku` missing / not running / permission denied gracefully with `PERMISSION_NOT_GRANTED` or `CAPABILITY_UNAVAILABLE`.
4. Wire 5-Tier Memory & Persistence:
   - Set `exportSchema = true` on `MemoryDatabase` with KSP `room.schemaLocation` configured.
   - Create `MemoryRepository` connecting `Working`, `Episodic`, `Semantic`, `Procedural` DAOs + `SystemMemoryDataStore`.
   - Persist task runs, checkpoints, step executions, and user preferences (never store tokens/credentials/raw sensitive screen text in plain logs).

#### Phase C — Fix `AIOrchestrator`, Workflow Loop & UI (`MainActivity.kt`)
1. Replace simulated `delay(1000)` in `AIOrchestrator.kt` with a real state machine:
   - `CREATED -> UNDERSTANDING -> PLANNING -> WAITING_APPROVAL -> RUNNING -> VERIFYING -> RECOVERING -> COMPLETED / PARTIAL / FAILED / CANCELLED`
   - Cancel/reject or queue concurrent `submitTask()` calls safely; support `pause()`, `resume()`, `cancel()`, and emergency stop.
   - Enforce `observeScreen() -> plan/select step -> check policy/permission -> execute via ExecutionRouter -> observeScreen() -> verify postcondition -> checkpoint to Room`.
2. Fix `MainActivity.kt` & `Theme.kt`:
   - Hoist `AIOrchestrator` appropriately (Activity/application-backed `ViewModel` or service-bound repository) so tab switching never kills a running task.
   - Fix Navigation 3 bottom bar tab switching (single-top tab state rather than infinitely appending to `backStack`) and guard `onBack` so root screen does not crash.
   - Add **Device & Permissions Diagnostics** UI in `DashboardScreen` / `SettingsScreen`: Accessibility status + shortcut to Accessibility Settings, Shizuku availability + permission request button, device info (`DeviceInfo`), Controlled/Advanced autonomy mode toggle, and Memory inspect/clear controls.
   - Replace `"Simulated Voice"` with real Android `SpeechRecognizer` + `RECORD_AUDIO` permission handling (or explicit `UNAVAILABLE` state with text fallback when mic permission is denied).

#### Phase D — Add Optional External Bridges (MobileRun & Appium/UiAutomator2)
1. Implement `MobileRunBridgeAdapter` (HTTP/WebSocket client to user-configured MobileRun host URL, disabled by default, MIT-safe clean boundary).
2. Implement `AppiumRemoteAdapter` (W3C WebDriver HTTP client to user-configured Appium/UiAutomator2 server URL, disabled by default).
3. Add `androidx.test.uiautomator` in `androidTest` for automated cross-app PoC verification.
4. Keep both external adapters disabled unless explicitly enabled and reachable in `Settings` / `CapabilityRegistry`; never duplicate native `Accessibility` actions when running locally.

#### Phase E — Verification, Testing & Honest Reporting (Mandatory Gate)
1. Write deterministic **Unit Tests** (`src/test/`) covering:
   - `MemoryDatabase` / repository logic & DataStore preferences
   - `ExecutionRouter` route selection, fallback, and no-duplication rules
   - `AIOrchestrator` state machine, cancellation, error handling (`PERMISSION_NOT_GRANTED`, `TARGET_NOT_FOUND`, `SCREEN_CHANGED`, `VERIFICATION_FAILED`), and concurrency safety
   - `ShizukuDeviceAdapter` & `MobileRunBridgeAdapter` / `AppiumRemoteAdapter` mocked/unavailable error paths
2. Run and verify:
   - `./gradlew testDebugUnitTest` (must pass 100%)
   - `./gradlew lintDebug` (0 errors, resolve warnings)
   - `./gradlew assembleDebug` (and verify `assembleRelease` R8 keep rules)
3. Connect a real Android device or emulator (`adb devices`) and run Phase 1 PoC + `androidTest` (`UiAutomator2`) tests:
   - App launch, semantic tap, text input, scroll/swipe, back navigation, rotation coordinate check, permission-denied graceful failure, and post-action verification.
4. Update `docs/PHASE_REPORTS/PHASE_1_REPORT.md` and `CHANGELOG.md` using the standard report template (`COMPLETE / PARTIAL / BLOCKED / NOT VERIFIED` — never claim device verification without a real connected device).

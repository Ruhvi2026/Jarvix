# JARVIX — Current State & Regression Baseline (Phase 0)

**Baseline Date:** 29 December 2026  
**Branch:** `main`  
**Baseline Commit SHA:** `c832b48389647d7e3dbafb3c7a00f58f637fca37`  
**Status:** Read-only code audit + baseline build/test evidence. Zero Kotlin/Gradle/resource code modified in Phase 0.

---

## 1. Build, Test & Artifact Baseline

Toolchain:
- **JDK:** Android Studio bundled JBR (`C:\Program Files\Android\Android Studio\jbr`)
- **Gradle / AGP / Kotlin:** Gradle 9.6.0, AGP `9.5.3`, Kotlin `2.2.10`
- **SDK:** `minSdk = 26`, `targetSdk = 37`, `compileSdk = 37`
- **Local backend CLIs:** `node v24.22.1`, `npm 11.19.1` (`wrangler`, `supabase`, `gh` not yet installed globally)

### Command Executed
```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleStandardDebug assemblePowerDebug testStandardDebugUnitTest testPowerDebugUnitTest --no-daemon --console=plain
```

### Results
| Task | Result | Details |
|---|---|---|
| `:app:assembleStandardDebug` | **PASS** | `app-standard-debug.apk` — **209.88 MB** |
| `:app:assemblePowerDebug` | **PASS** | `app-power-debug.apk` — **209.89 MB** |
| `:app:testStandardDebugUnitTest` | **FAIL (216/217 pass)** | `ComparisonSynthesizerTest > parseSynthesisResponse_extractsBestPickSpokenAndReport` failed at `ComparisonSynthesizerTest.kt:64` |
| `:app:testPowerDebugUnitTest` | **FAIL (216/217 pass)** | Same failure at `ComparisonSynthesizerTest.kt:64` |

*(Note: `app/build/outputs/apk/debug/app-debug.apk` of 138.7 MB is a leftover pre-flavor artifact from an older build.)*

---

## 2. Merged Manifest & Dependency Audit

Verified in `app/build/intermediates/merged_manifest/standardDebug/.../AndroidManifest.xml` vs `powerDebug`:

- **Standard leaks Power metadata/permission** because `shizuku-api` and `shizuku-provider` are global `implementation` deps in `app/build.gradle.kts`:
  - `moe.shizuku.manager.permission.API_V23` is present in Standard merged manifest.
  - `<meta-data android:name="moe.shizuku.client.V3_SUPPORT" android:value="true" />` is present in Standard merged manifest.
- **Standard APK size bloat (209.88 MB ≈ Power 209.89 MB)** due to global `mediapipe-tasks-genai`, `tensorflow-lite`, `tensorflow-lite-support`, `onnxruntime-android`, and un-split Power classes in `src/main`.
- **Standard `uses-native-library`**: `libOpenCL.so`, `libOpenCL-car.so`, `libOpenCL-pixel.so` pulled into Standard.
- **Manifest vs runtime mismatch**: `SettingsScreen.kt` and `ChatScreen.kt` request `ACCESS_FINE_LOCATION` at runtime, though only `ACCESS_COARSE_LOCATION` is declared in `src/main/AndroidManifest.xml`.
- **Package ID blocker for Play Store**: `applicationId = "com.example.jarvix"` (cannot be published to Google Play).
- **Instrumented test mismatch**: `ExampleInstrumentedTest.kt` asserts `"com.example.jarvix"` and fails on `power` flavor (`applicationIdSuffix = ".power"`).

---

## 3. Feature & Safety Execution Path Inventory

### Verified Existing Foundation (`src/main`)
- Orchestration: `AIOrchestrator.kt` (AI-first routing, deterministic fallback, closed-loop agent, comparison sub-agent, Room checkpoints, TTS/follow-up, cancel/Stop).
- Planner & Agent Loop: `LlmAgentPlanner.kt`, `DefaultAgentPlanner.kt`, `PhoneUseAgentLoop.kt` (Drive / Guide / Dry-Run), `ComparisonSubAgentRunner.kt`.
- Safety: `HardGuardrailEngine.kt` (28 blocked packages + substrings + custom blocklist, URI host check, CAPTCHA/2FA handover, editable CVV/PIN/card credential pause, payment/coupon/irreversible keyword checks).
- Storage & Security: Room v4 (`MemoryDatabase`), `SystemMemoryDataStore`, `EncryptedSecretsStore` (Android Keystore AES-256-GCM), backup exclusions (`backup_rules.xml`, `data_extraction_rules.xml`), cleartext HTTP blocked except loopback (`network_security_config.xml`).
- Voice: `WakeWordService`, `WakeWordEngine` (`VadGatedWakeWordEngine` & `AndroidKeywordWakeWordEngine`), `VadDetector`, `AudioCaptureManager`, `AudioFocusHelper`, `CallStateMonitor`, `TtsManager`, `SttManager`, `AndroidNativeSttProvider`, `GoogleVoiceSttProvider`, `WhisperSttProvider`.

### Confirmed Security, Safety & Architecture Gaps
1. **Unchecked execution paths**:
   - `AIOrchestrator.executeRemainingSteps()` checks `DefaultAutonomyPolicy.canExecuteTool()` (always `true`) and does not call `HardGuardrailEngine`.
   - `AIOrchestrator.executeNativeOrControllerAction()` (`SearchInApp` manual fallback) taps `"Search"` and enters text without guardrails.
   - `AIOrchestrator.handleConversation()` and `ReadActiveScreen` can send screen text to the LLM without calling `HardGuardrailEngine.evaluateScreen()`.
2. **Coordinate tap bypass**: `UIAction.TapNormalized` (`tap_xy`) sets `target = null` and `targetElement = null`, bypassing all keyword checks in `HardGuardrailEngine.evaluateAction()`.
3. **Missing `OpenWebUrl` domain check**: `HardGuardrailEngine.evaluateAction()` checks `LaunchTarget` packages, not `OpenWebUrl` domains.
4. **Redaction & scan bounds**: `NodeTreePruner.kt` does not redact `contentDescription` on sensitive fields; `evaluateScreen()` inspects only the first 120 elements (vs 600 collected).
5. **Screenshot race**: `PhoneUseAgentLoop` checks `liveForegroundPackageProvider()` before dispatching actions, not immediately before `captureForLlm()`.
6. **`ask_confirmation` defect**: `LlmAgentPlanner` maps `ask_confirmation` to `UIAction.RequestScreenshot(msg)` with `requiresConfirmation = true`, which fails with `CAPABILITY_UNAVAILABLE` after user approval.
7. **HTTP cancellation**: `CloudGatewayLlmProvider` uses blocking `HttpURLConnection` without hooking coroutine cancellation to `connection.disconnect()`.
8. **Client-side keys & Local LLM**: `CloudGatewayLlmProvider`, `WhisperSttProvider`, `SettingsScreen`, `ChatScreen`, `OnboardingScreen`, and `AssistantOverlayActivity` still expose API keys, URLs, and `Force Offline` / `LocalOnDeviceLlmProvider`. `CLOUD_CONSENT_GRANTED` is unused. `WhisperSttProvider` lacks HTTPS enforcement.
9. **Standard/Power coupling**: `JarvixAccessibilityService`, `AccessibilityDeviceAdapter`, `ShizukuDeviceAdapter`, `MobileRunBridgeAdapter`, and `accessibility_service_config.xml` remain in `src/main`, referenced by `JarvixContainer`, `AIOrchestrator`, `ExecutionRouter`, `DashboardScreen`, `SettingsScreen`, `OnboardingScreen`, `NodeTreePruner`, and `app/src/main/keepRules/rules.keep`. `standard/EditionExecutionFactory.kt` still wires `MobileRunBridgeAdapter`.
10. **Backend & CI**: 0% implemented (`jarvix-backend/` and `.github/workflows/` do not exist yet).

---

## 4. Known Device Issue Baseline (Redmi Note 13 5G, Android 15)

- **Reported behavior:** While watching videos on Facebook or YouTube with Voice Wake-Up enabled, the mic dot periodically activates and briefly pauses the video until manually resumed.
- **Root cause verified in code:**
  - `app/src/main/assets/models/silero_vad.onnx` is absent, so `SileroVadDetector` falls back to `EnergyFallbackVadDetector`.
  - `VadGatedWakeWordEngine` currently has `keywordSpotter = null`, so any loud audio or speaker speech triggers a handoff to `AndroidKeywordWakeWordEngine` (`SpeechRecognizer`), which requests `AudioFocus` and pauses media playback.
  - Even with `silero_vad.onnx` alone, human speech in videos will still trigger VAD.
- **Note on mic indicator:** Android 15 enforces the corner green microphone indicator for any third-party app reading `AudioRecord` (expected and acceptable per product decision). The video-pause issue is fully fixable via (1) `AudioManager.isMusicActive` guard + dynamic v4/v5 `silero_vad.onnx`, and (2) an on-device Keyword Spotter (`KeywordSpotterEngine` via Sherpa-ONNX / openWakeWord) so `SpeechRecognizer` never opens until `"JarviX"`/`"Jarvis"` matches.

---

## 5. Regression Checklist (for Subsequent Phases)
- [ ] Chat text request, streaming, retry, immediate Stop cancel.
- [ ] Manual mic, Android-native STT, TTS, 3s follow-up listening.
- [ ] Wake word enabled/disabled; Facebook/YouTube playback does NOT pause during passive listening (Redmi Note 13 5G, Android 15).
- [ ] Native controls: alarm, timer, volume, flashlight, settings panel, maps, play media, web search.
- [ ] Standard Local/Weather coarse-location context works without Fine Location.
- [ ] Calls: preferred contact Direct Call, new/ambiguous contact mandatory confirmation, call-guard silence during cellular/VoIP calls.
- [ ] Power Phone Agent: observe, tap, type, scroll, verify, recover, Guide/Dry-Run.
- [ ] Safety: banking/UPI/wallet/password block, payment block, `tap_xy` fail-closed, `OpenWebUrl` block, `ReadActiveScreen`/conversation leak block, CAPTCHA/2FA handover, Stop halts step N+1.
- [ ] Auth, quota, offline safe-pause (no local LLM fallback), and Standard APK artifact verification (`apkanalyzer`).

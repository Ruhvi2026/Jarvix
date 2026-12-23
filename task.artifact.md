# Implementation Tasks - JarviX Hybrid AI & Offline Mode

- [x] Phase 1: Core Architecture & Speech Recognition Foundations
- [x] Phase 2: Dual Speech-To-Text Architecture
- [x] Phase 3: Speech-To-Text Manager & Language Routing
- [x] Phase 4: Model-Agnostic LLM Provider Interface
- [x] Phase 5: Structured Planner and Tool Registry
- [x] Phase 6: Execution and Verification Hardening
- [x] Phase 7: Memory Repository and Resumable Tasks
- [x] Phase 8: Hybrid/Local AI and Offline Behavior
  - [x] Step 8.1: Update AIProviderManager and SttManager to handle offline fallback seamlessly (routing STT to AndroidNativeSttProvider / local Whisper and LLM to LocalOnDeviceLlmProvider when offline).
  - [x] Step 8.2: Update SettingsScreen and ChatScreen in MainActivity.kt to display an "Offline Mode / Hybrid AI" status banner and force-offline toggle chip.
- [x] Phase 9: Optional Bridges and Release Hardening
  - [x] Step 9.1: Update MobileRunBridgeAdapter to parse remote JSON UI element arrays into UiElement nodes during observeScreen().
  - [x] Step 9.2: Update AppiumRemoteAdapter with explicit deprecation documentation, returning isAvailable() = false and ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE).
  - [x] Step 9.3: Update ShizukuDeviceAdapter to implement Shizuku.OnRequestPermissionResultListener and binder death recipient callbacks.
  - [x] Step 9.4: Run Final Verifications (Unit Tests & Assemble Debug)

- [x] **Task 2: Local LLM Model Download & Setup**
  - [x] Add TensorFlow Lite dependencies
  - [x] Update SystemMemoryDataStore with Local Model URI
  - [x] Add Local Model download & browse UI to SettingsScreen
  - [x] Setup basic Interpreter logic in LocalOnDeviceLlmProvider

- [x] **Task 3: Cleanup Fake LLM Provider & Enforce Unconfigured Provider Warnings**
  - [x] Delete FakeLlmProvider.kt
  - [x] Update DefaultAIProviderManager.kt to remove FakeLlmProvider references and return null if no Cloud/Local provider is configured
  - [x] Update AIOrchestrator.kt to emit "No AI Provider configured. Please set up Cloud API or Local LLM in Settings." when no active/configured provider exists

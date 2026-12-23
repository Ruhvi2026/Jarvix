# Project Plan

## Implementation Steps

### Task_1_Settings_Cloud_Shizuku: Update SettingsScreen UI for Cloud API Gateway inputs and Shizuku helper text, and update SystemMemoryDataStore to save API credentials.
- **Status:** COMPLETED
- **Acceptance Criteria:**
  - Settings UI shows Cloud API fields (with masked API key toggle, model fetch feedback, test response) and Shizuku helper text
  - Credentials save successfully in `SystemMemoryDataStore` and sync live to `CloudGatewayLlmProvider`
  - `system_memory.preferences_pb` excluded from unencrypted cloud backup (`backup_rules.xml` & `data_extraction_rules.xml`)

### Task_2_Local_LLM_TFLite: Add TFLite dependencies, add download button and file picker for model selection in SettingsScreen, persist URI, and initialize TFLite model in LocalOnDeviceLlmProvider.
- **Status:** PARTIAL (Host build/unit verified; on-device `.tflite` loading pending connected device)
- **Acceptance Criteria:**
  - Resolved `tensorflow-lite-support` / `litert` duplicate namespace conflict; kept clean `org.tensorflow:tensorflow-lite:2.16.1` in `libs.versions.toml` & `app/build.gradle.kts`
  - Model file picker (`OpenDocument`) safely handles `SecurityException` on `takePersistableUriPermission` and persists URI in `SystemMemoryDataStore`
  - `LocalOnDeviceLlmProvider` validates/loads `Interpreter` safely with `use` / `close()` cleanup and R8 keep rules

### Task_3_Echo_Bug_Fix: Update FakeLlmProvider and offline fallback logic to return clear mock/error messages instead of echoing input.
- **Status:** COMPLETED
- **Acceptance Criteria:**
  - `FakeLlmProvider` returns clear `[Mock Mode]` message
  - `CloudGatewayLlmProvider`, `LocalOnDeviceLlmProvider`, and `DefaultIntentClassifier` state clearly when API key or model is missing instead of echoing user input

### Task_4_Run_Verify: Verify application stability, confirm alignment with user requirements, and verify unit tests, lint, and APK build.
- **Status:** PARTIAL (Host Gradle `testDebugUnitTest`, `lintDebug`, `assembleDebug` verified; physical device/emulator run `NOT VERIFIED`)
- **Acceptance Criteria:**
  - All unit tests pass (`testDebugUnitTest`)
  - `lintDebug` passes with 0 errors
  - `assembleDebug` builds cleanly
  - On-device runtime & E2E verification to be run in Android Studio with a connected device/emulator

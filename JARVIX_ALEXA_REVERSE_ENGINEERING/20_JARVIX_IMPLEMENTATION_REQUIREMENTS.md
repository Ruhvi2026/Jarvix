# 20 — JarviX Implementation Requirements

> **Preservation Constraint:** No existing JarviX files were modified during this research phase. All requirements below map onto JarviX's existing package structure (`MainActivity`, `AIOrchestrator`, `ExecutionRouter`, `DeviceController`, `SttManager`, `AIProviderManager`, `MemoryDatabase`, `SystemMemoryDataStore`).

---

## 1. Android & Platform Requirements

| Requirement ID | Component / Area | Exact Specification | Edition Scope |
| :--- | :--- | :--- | :---: |
| **REQ-AND-01** | **Foreground Services** | Declare `foregroundServiceType="microphone"` for active voice/wake-word capture and `"mediaPlayback"` for long TTS/audio sessions; supply runtime notification matching Android 14–17 rules. | Standard & Power |
| **REQ-AND-02** | **Backup & Security Config** | Set `android:allowBackup="false"` OR enforce strict `backup_rules.xml` / `data_extraction_rules.xml` excluding `MemoryDatabase`, `DataStore`, and Keystore-wrapped API keys; enforce `network_security_config.xml` (`cleartextTrafficPermitted="false"`). | Standard & Power |
| **REQ-AND-03** | **Assistant Entrypoints** | Add `TileService` (`AskJarvixTileService`), Jetpack `Glance` Quick Action widget, and optional `ACTION_PROCESS_TEXT` receiver to route selected text straight into `ChatScreen` / `AIOrchestrator`. | Standard & Power |
| **REQ-AND-04** | **Package `<queries>`** | Declare explicit `<queries>` intents/packages only for apps JarviX integrates with (browsers, Spotify/media, messaging) to comply with Android 11+ package visibility. | Standard & Power |
| **REQ-AND-05** | **Edition Isolation** | Keep `BIND_ACCESSIBILITY_SERVICE`, `ShizukuProvider`, and optional `BIND_NOTIFICATION_LISTENER_SERVICE` strictly in the `power` source set/build flavor, never bundled silently in Play `standard`. | Power Only |

---

## 2. Voice, STT & Audio Requirements

| Requirement ID | Component / Area | Exact Specification | OSS / Free Dependency |
| :--- | :--- | :--- | :--- |
| **REQ-AUD-01** | **Audio Capture & DSP** | `AudioRecord` (16 kHz, mono, 16-bit PCM) + Android `AcousticEchoCanceler` & `NoiseSuppressor` (attached when `isAvailable()`). | Android Platform API |
| **REQ-AUD-02** | **Local VAD** | Integrate `SileroVadDetector` inside `SttManager` to detect speech onset/endpointing locally before closing mic or cutting Whisper chunks. | `com.microsoft.onnxruntime:onnxruntime-android` + Silero VAD v5/v6 ONNX (MIT) |
| **REQ-AUD-03** | **Local Exit/Interrupt Gate** | Fast Kotlin keyword/fuzzy matcher (`"stop"`, `"cancel"`, `"থামো"`, `"বন্ধ করো"`) that interrupts `TextToSpeech` and cancels active `AIOrchestrator` jobs immediately. | Pure Kotlin |
| **REQ-AUD-04** | **Dual STT Routing** | `SttManager` routes dynamically between `AndroidNativeSttProvider` (`SpeechRecognizer`), `WhisperLocalProvider` (whisper.cpp / Sherpa-ONNX), and remote Whisper fallback when offline/Banglish dictates. | `whisper.cpp` / `sherpa-onnx` (MIT/Apache 2.0) |
| **REQ-AUD-05** | **TTS & Audio Focus** | `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) before TTS playback; pause/duck background music during assistant response and restore focus on completion/barge-in. | Android `AudioManager` + `TextToSpeech` |

---

## 3. Frontend (Jetpack Compose) Requirements

1. **Assistant Overlay Bottom Sheet:** Compact `ModalBottomSheet` preserving Material 3 dark theme (`Theme.kt`) showing live state pills (`Listening…` / `Thinking…` / `Speaking…` / `Executing…`), live transcript preview, stop button, and error/retry banner.
2. **Permission Onboarding Primers:** Two-step rationale dialogs explaining *why* Mic, Notifications, Accessibility (Power), or Shizuku (Power) are needed, with one-tap redirect to App Settings when denied permanently.
3. **Model & Storage Controls (`SettingsScreen`):** Show downloaded local LLM/Whisper/Silero model disk sizes, `"Force Offline / Hybrid Mode"` status, and `"Clear Conversation Memory"` action.

---

## 4. Backend / AI Provider Dependencies

- **`AIProviderManager`:** Provider-neutral streaming interface supporting Cloud gateways (Gemini / OpenAI-compatible SSE) AND `LocalOnDeviceLlmProvider` (TFLite / MediaPipe / llama.cpp), emitting structured JSON tool calls only when user intent requires action (preventing conversational fallbacks like `PressBack`).
- **Verification & Memory Gate:** Every `DeviceController` step persists checkpoints via `MemoryRepository` (`Room`) and verifies task postconditions before emitting `ExecutionState.COMPLETED`.

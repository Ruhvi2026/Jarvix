# 18 — JarviX Feature Adoption Matrix

> **Alignment Rule:** Recommendations below preserve all existing JarviX foundations (`Jetpack Compose + Material 3`, Navigation 3, `AIOrchestrator`, `DeviceController`/`ExecutionRouter`, `Accessibility`/`Shizuku`/`MobileRun` boundaries, dual `SttManager`, Hybrid `AIProviderManager`, Room `MemoryDatabase`, `SystemMemoryDataStore`, and Standard vs. Power Edition separation).

---

## Category A — Features JarviX Should Consider Adopting

### A1. On-Device Silero VAD (`silero_vad.onnx`) for Smart Endpointing
- **Why Useful:** Reduces cloud STT latency and unnecessary streaming bandwidth by detecting start/end of speech locally (~2.2 MB model in Alexa).
- **Android Components:** `AudioRecord` PCM capture wrapper inside `SttManager`, ONNX Runtime Android (`com.microsoft.onnxruntime:onnxruntime-android`), coroutine stream pipeline.
- **Frontend Components:** Live listening waveform / `"Listening…"` vs. `"Thinking…"` state indicator in `ChatScreen`.
- **Backend / AI Dependencies:** None for VAD; feeds cleaner audio segments to Whisper (local/cloud) or `SpeechRecognizer`.
- **Required Permissions:** `RECORD_AUDIO`.
- **Implementation Complexity:** Medium.
- **Potential Limitations:** Adds ~15–30 MB APK weight if bundling full ONNX Runtime; needs 16 kHz PCM audio buffering.
- **Free / Open-Source Alternatives:** **Silero VAD** (MIT License) via `onnxruntime-android`, or lightweight **WebRTC VAD** (BSD License).

### A2. Local INT8 Exit / Stop-Command Classifier (or Fast Rule + Tiny Model Gate)
- **Why Useful:** Instant `"stop"`, `"cancel"`, `"mute"`, `"never mind"` interruption without waiting for an LLM cloud round-trip (Alexa uses `exit_intent_model_int8.onnx`, 0.61 MB).
- **Android Components:** Lightweight keyword/regex pre-filter + optional TFLite/ONNX classifier in `AIOrchestrator` before routing to LLM or `DeviceController`.
- **Frontend Components:** Instant cancellation feedback + Stop/Interrupt floating button.
- **Backend / AI Dependencies:** Zero cloud dependency.
- **Required Permissions:** None beyond `RECORD_AUDIO` if voice-triggered.
- **Implementation Complexity:** Low (rule/fuzzy matching) to Medium (INT8 GRU/TFLite).
- **Potential Limitations:** Needs multilingual tokens (English, Bengali, Banglish) for JarviX's target users.
- **Free / Open-Source Alternatives:** Kotlin fuzzy matcher + TFLite/ONNX INT8 text classifier trained on bilingual exit phrases.

### A3. Distinct Assistant State Machine & Multimodal Feedback (Audio Chimes + Captions + Thinking State)
- **Why Useful:** Immediate acoustic + visual confirmation (`IDLE` → `LISTENING` → `THINKING` → `SPEAKING` / `EXECUTING` → `ERROR`) improves perceived responsiveness and prevents user confusion during network/LLM latency.
- **Android Components:** `StateFlow<ExecutionState>` in `AIOrchestrator`, lightweight `SoundPool` / `MediaPlayer` for `.ogg` wake/end/error chimes, TTS manager (`TextToSpeech` + optional cloud TTS).
- **Frontend Components:** Compose `ModalBottomSheet` overlay, Lottie/Compose animated indicator, TTS mute toggle, explicit retry banner (`"No network found — Tap to retry"`).
- **Backend / AI Dependencies:** None for chimes/state UI; streaming SSE/WebSocket from `AIProviderManager` accelerates `THINKING` → `SPEAKING`.
- **Required Permissions:** `VIBRATE` (optional haptics).
- **Implementation Complexity:** Low.
- **Potential Limitations:** Must respect device silent/DND mode and audio focus.
- **Free / Open-Source Alternatives:** Compose `Canvas` animations + `Lottie-Compose` (Apache 2.0) + CC0/original `.ogg` audio cues.

### A4. System Assistant Triggers (`ASSIST`, Quick Settings Tile, Widget, `PROCESS_TEXT`)
- **Why Useful:** Lets users invoke JarviX from anywhere on Android (power/gesture assistant, notification shade tile, home screen widget, or highlighted text `"Ask JarviX"`) without opening the full app first.
- **Android Components:** `TileService` (`BIND_QUICK_SETTINGS_TILE`), `AppWidgetProvider` (Jetpack Glance), `Activity` handling `android.intent.action.ASSIST` and `android.intent.action.PROCESS_TEXT`.
- **Frontend Components:** Compact transparent/bottom-sheet `AssistantOverlayActivity` (like Alexa's `AlexaUIActivity` / `RaOverlayService`).
- **Backend / AI Dependencies:** Reuses existing `AIOrchestrator` and `AIProviderManager`.
- **Required Permissions:** `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE_MICROPHONE` (when capturing audio in overlay).
- **Implementation Complexity:** Low–Medium.
- **Potential Limitations:** Google Play requires clear disclosure if registering as a default digital assistant (`ASSIST`).
- **Free / Open-Source Alternatives:** Pure Android Jetpack `Glance` + standard Android `TileService` APIs.

### A5. Strict Android 14+ Foreground Service Typing & `allowBackup="false"` Hygiene
- **Why Useful:** Prevents OS crashes (`MissingForegroundServiceTypeException`) on Android 14–17 and protects local Room memories / API configs from unencrypted backups.
- **Android Components:** Separate `foregroundServiceType="microphone"`, `"mediaPlayback"`, `"dataSync"`, plus `android:allowBackup="false"` (or strict `data_extraction_rules.xml`).
- **Frontend Components:** Permission rationale bottom sheets modeled after Alexa's `"While using the app"` primer dialogs.
- **Backend / AI Dependencies:** None.
- **Required Permissions:** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`.
- **Implementation Complexity:** Low.
- **Potential Limitations:** Microphone FGS cannot start silently from background on Android 14+ unless triggered from foreground/exempted context (e.g., tile, widget, activity, or active Accessibility/Companion exemption).
- **Free / Open-Source Alternatives:** Standard AndroidX / Platform APIs.

---

## Category B — Features JarviX Should Redesign or Improve

### B1. Always-On Wake Word (Redesign for Privacy, Battery & OSS Stack)
- **Why Useful:** Hands-free `"Hey JarviX"` activation mirrors Alexa's core UX, but Alexa uses proprietary closed-source `PryonLite2000` and needs battery optimization exemptions.
- **Redesign for JarviX:** Make wake-word **opt-in**, explicitly gated by a persistent foreground notification + clear privacy indicator, and avoid lock-screen execution by default unless user accepts explicit security warning (matching Alexa's `"not a secure feature"` disclosure).
- **Android Components:** Isolated wake-word `ForegroundService` (`microphone`), `AudioRecord` ring buffer, `WakeWordEngine` interface behind `SttManager`.
- **Frontend Components:** Settings toggle, sensitivity slider, battery-impact indicator.
- **Backend / AI Dependencies:** 100% local inference.
- **Required Permissions:** `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`.
- **Implementation Complexity:** High.
- **Potential Limitations:** Continuous mic usage increases battery consumption without Qualcomm/OEM hardware DSP offload.
- **Free / Open-Source Alternatives:** **openWakeWord** (Apache 2.0, runs on ONNX/TFLite), **Sherpa-ONNX KWS** (Apache 2.0, multilingual), or **Picovoice Porcupine** (proprietary freemium — OSS preferred for JarviX).

### B2. Capability Agent / Typed Directive Architecture (Adapt to JarviX `ToolRegistry` & `ExecutionRouter`)
- **Why Useful:** Alexa binds every feature as an isolated `CapabilityAgent` receiving typed `Directive` payloads, whereas JarviX uses `AIOrchestrator` → `ToolRegistry` → `DeviceController`.
- **Redesign for JarviX:** Keep JarviX's in-process Kotlin `ToolRegistry` + `ExecutionRouter` (avoid Alexa's 142 heavy manifest IPC `Service` classes!), while adopting Alexa's **typed `Directive` / `ActionResult` lifecycle** (`Header`, `Payload`, `CancellationReason`, `ExceptionEncountered` reporting, and capability handshake).
- **Android Components:** Kotlin sealed interfaces (`AssistantDirective`, `ToolCapability`), `ExecutionRouter`, `JarvixAccessibilityService` (Power Edition), `ShizukuDeviceAdapter` (Power Edition).
- **Frontend Components:** Step-by-step execution timeline + approval prompt card for high-risk actions.
- **Backend / AI Dependencies:** Structured LLM tool-calling (`AIProviderManager`).
- **Required Permissions:** Edition-scoped (Standard: basic intents/WebView; Power: Accessibility / optional Shizuku).
- **Implementation Complexity:** Medium.
- **Potential Limitations:** Requires strict Play Policy separation between Standard and Power editions.
- **Free / Open-Source Alternatives:** Pure Kotlin coroutines + `kotlinx.serialization`.

### B3. Notification Reading & Smart Reply (Simplify via `NotificationListenerService`)
- **Why Useful:** Alexa parses WhatsApp/Slack/Gmail notifications using `parser_templates.json` regexes and reads them via TTS.
- **Redesign for JarviX:** Replace brittle per-app regexes with LLM/structured summarization (only when user explicitly enables notification reading and uses local/approved AI), plus Android's native `Notification.Action` `RemoteInput` direct-reply API.
- **Android Components:** Optional `JarvixNotificationListenerService` (`BIND_NOTIFICATION_LISTENER_SERVICE`), scoped redaction filter.
- **Frontend Components:** Toggle per app + privacy warning (never send raw private notifications to cloud without consent).
- **Backend / AI Dependencies:** Local LLM (`LocalOnDeviceLlmProvider`) preferred for private notifications, or consented Cloud LLM.
- **Required Permissions:** `BIND_NOTIFICATION_LISTENER_SERVICE` (special OS settings grant).
- **Implementation Complexity:** Medium.
- **Potential Limitations:** Google Play restricts `NotificationListenerService` unless core to declared user-facing utility; consider reserving advanced cross-app notification automation for **Power Edition** or tightly scoped Standard feature.
- **Free / Open-Source Alternatives:** Standard Android `NotificationListenerService` + `RemoteInput`.

### B4. Encrypted Local Storage (Lighter Alternative to 5.5 MB `libsqlcipher.so` if Needed)
- **Why Useful:** Alexa protects local comms DBs with SQLCipher and blocks backups (`allowBackup="false"`).
- **Redesign for JarviX:** Keep JarviX's existing **Room `MemoryDatabase`** + **`SystemMemoryDataStore`**; encrypt sensitive API keys/tokens in **Android Keystore (`EncryptedSharedPreferences` / Tink AES-GCM)** and redact/encrypt sensitive Room columns or optionally plug `net.zetetic:sqlcipher-android` if full DB encryption is needed.
- **Android Components:** `MemoryDatabase`, `MemoryRepository`, Google **Tink** / Android Keystore AEAD.
- **Frontend Components:** Memory management & "Clear Local Memory" controls in `SettingsScreen`.
- **Backend / AI Dependencies:** None.
- **Required Permissions:** None.
- **Implementation Complexity:** Low–Medium.
- **Potential Limitations:** Note `androidx.security:security-crypto` deprecation in newer Jetpack — prefer direct `KeyStore` + **Google Tink** (`com.google.crypto.tink:tink-android`).
- **Free / Open-Source Alternatives:** Google Tink (Apache 2.0) + Room + SQLCipher-Android (BSD).

---

## Category C — Features Irrelevant or Unsuitable for JarviX

| Alexa Feature | APK Evidence | Why Unsuitable / Rejected for JarviX |
| :--- | :--- | :--- |
| **React Native + 118 MB Hermes JS Runtime** | `index.bundle.hbc` (118.3 MB), `libreactnative.so`, `libhermes.so` | Duplicates JarviX's clean **Jetpack Compose + Material 3** UI, bloats APK by ~135+ MB, and complicates Android native service integration. |
| **Dual Maps Engines (HERE SDK + Mapbox = ~70 MB)** | `libheresdk.so`, `libmapbox-maps.so`, `assets/geoviz/` | Irrelevant to an AI assistant/device agent; JarviX can delegate navigation via standard Android `geo:` / Maps intents. |
| **Proprietary VoIP / SIP / Telecom Stack** | `libpjsua2.so`, `libjingle_peerconnection_so.so`, `TelecomConnectionService` | JarviX can trigger phone calls via standard Android `ACTION_DIAL` / `ACTION_CALL` or Accessibility rather than operating its own SIP server infrastructure. |
| **Amazon Hardware / Echo Onboarding (FFS, BLE, Matter CHIP)** | `libCHIPController.so`, `com.amazon.whisperjoin.*` | Ties to Amazon Echo hardware ecosystem; out of scope for JarviX's mobile AI assistant mission. |
| **FireOS / Multi-App Leader Selection / Branch.io / Bugsnag** | `com.fireos.sdk.*`, `LeaderSelectionService`, `io.branch.sdk` | Vendor-specific multi-app arbitration and heavy commercial ad/attribution SDKs unnecessary for JarviX. |
| **Amazon MAP / Cross-App SSO** | `com.amazon.identity.*` | Proprietary Amazon account infrastructure; JarviX needs standard OAuth/Firebase/Passkey or local-first auth. |

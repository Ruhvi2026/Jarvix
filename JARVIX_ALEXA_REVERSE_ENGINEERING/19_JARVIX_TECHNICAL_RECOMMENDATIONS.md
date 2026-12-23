# 19 — JarviX Technical Recommendations

## 1. Strategic Architecture Comparison: Alexa vs. JarviX (`VERIFIED`)

| Dimension | Amazon Alexa (`2.2.739222.0`) | Recommended JarviX Architecture |
| :--- | :--- | :--- |
| **UI Stack** | React Native (118 MB HBC) + Compose + 730 XMLs + APL | **Pure Jetpack Compose + Material 3** (preserving `Theme.kt` & Navigation 3) |
| **Voice Activation** | Proprietary `PryonLite2000` + `Silero VAD v6.2` + `Blueshift DSP` | `SttManager` + **Silero VAD (`onnxruntime-android`)** + **openWakeWord / Sherpa-ONNX** (optional opt-in) |
| **STT** | Cloud AVS streaming only (no OS `SpeechRecognizer`) | **Dual Hybrid STT:** Android `SpeechRecognizer` (fast/free) + **Whisper** (local/remote) for Bengali, English & Banglish |
| **Local Intent Gate** | `exit_intent_model_int8.onnx` (stop/exit classifier) | Local fast rule/regex + optional tiny INT8 exit/command classifier before calling LLM |
| **Device Automation** | **None** (`BIND_ACCESSIBILITY_SERVICE` absent) — cloud skills only | **Unified `DeviceController`:** `AccessibilityDeviceAdapter` + `ShizukuDeviceAdapter` (Power Edition) + optional `MobileRunBridgeAdapter` |
| **Persistence** | SQLCipher + Room (`MultiInstanceInvalidation`) + DataStore | **Room (`MemoryDatabase`)** + **`SystemMemoryDataStore`** + **Google Tink / Keystore** for API secrets |
| **Process Model** | 6+ isolated processes (`:alexa`, `:alexa_authservice`, etc.) | Single process initially; optional `:voice` process only if continuous wake-word is enabled later |
| **Footprint** | ~472 MB bundle | **~20–45 MB** (Standard) / **~50–80 MB** (with local Whisper/Silero ONNX) |

---

## 2. Recommended Target Voice & Agent Pipeline for JarviX

```mermaid
flowchart TD
    Trigger["User Trigger: Mic Button / QS Tile / ASSIST / Optional WakeWord"] --> Mic["AudioCaptureManager (16kHz PCM)"]
    Mic --> VAD["Silero VAD (onnxruntime-android)"]
    VAD -->|Speech Segment| ExitGate["Local Fast Exit/Stop Gate (stop, থামো, cancel)"]
    ExitGate -->|Exit Match| Abort["Cancel TTS & Current Task Immediately"]
    ExitGate -->|Normal Utterance| STT["SttManager: SpeechRecognizer OR Whisper (bn/en/Banglish)"]
    STT --> Orch["AIOrchestrator (Single-flight Mutex + Cancellation)"]
    Orch -->|Chat / Q&A| LLM["AIProviderManager (Cloud Gateway OR Local LLM)"]
    Orch -->|Device Action| Router["ExecutionRouter -> DeviceController (Power Edition)"]
    Router --> Verify["Postcondition Verification + Room Memory Checkpoint"]
    LLM --> TTS["TtsManager (Android TTS / Streaming Audio + Captions)"]
    Verify --> TTS
```

---

## 3. Concrete Technical Patterns Borrowed & Improved from Alexa

1. **Pre-Roll Ring Buffer on Wake Word (`WakeWordIndices` Pattern):** If JarviX enables wake-word mode, maintain a 1.5–2.0 second circular PCM buffer in RAM so when `"JarviX"` triggers, the user's trailing words (`"...open WhatsApp"`) aren't clipped during mic handoff.
2. **Typed `Directive` / `ActionResult` Contract:** Model Alexa's `Directive` + `DirectiveCancellationReason` + `ExceptionEncountered` contract inside `AIOrchestrator` so every tool call has a deterministic `traceId`, timeout, cancellation hook, and structured failure feedback to the LLM.
3. **Explicit Primer & Fallback-to-Settings Dialogs:** Alexa's `HandsFreePermission` strings show best-practice UX for Android 11+ `"While using the app"` mic permissions and permanently-denied App Info redirects — adopt this pattern cleanly for JarviX's Mic, Notification, Accessibility, and Shizuku onboarding.
4. **Audio Cues (`SoundPool`):** Play short non-blocking `<100ms` `.ogg` chimes on start-listening, endpointing (speech stopped), and error states so hands-free users know JarviX's state without looking at the screen.
5. **Preserve Standard vs. Power Edition Boundary:** Keep Google Play `Standard` strictly focused on AI conversation, dual STT, memory, WebView browser agent, and approved intents/widgets; keep `AccessibilityService`, `Shizuku`, and `NotificationListenerService` cross-app control cleanly isolated in `Power` Edition.

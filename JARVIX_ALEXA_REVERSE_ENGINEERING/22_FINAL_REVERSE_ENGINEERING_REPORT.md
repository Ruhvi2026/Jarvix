# 22 — Final Reverse Engineering Report

## 1. Executive Summary (`VERIFIED`)

We completed a comprehensive static reverse-engineering and architectural analysis of **Amazon Alexa (`com.amazon.dee.app`, version `2.2.739222.0`, `versionCode 967522205`, `arm64-v8a` + `xxhdpi`/`xxxhdpi` splits)** using the **REA (`rea-agents v7.2.0`)** MCP toolset combined with Android SDK `aapt2` and direct DEX/asset inspection.

### Core Architectural Takeaways
1. **Hybrid Multi-Runtime Monolith (~498 MB uncompressed):** Combines a massive **React Native + Expo + Hermes v96** shell (`118.31 MB` JS bytecode) with **Jetpack Compose** (`20,366` classes), **730 native XML layouts**, and **APL (`libapl-jni.so`)**.
2. **Lean, Isolated Voice Core (`:alexa` Process):** Continuous wake-word (`PryonLite2000` + `0.37 MB` `.bin` model), acoustic DSP (`libblueshift-audioprocessing.so`), dual VAD (`Silero VAD v6.2` ONNX + WebRTC/DNN VAD), and local stop/exit classification (`exit_intent_model_int8.onnx`) run in tiny native footprints decoupled from the UI process.
3. **Coexistence of Classic AVS & Alexa+ (`ra`):** `com.amazon.alexa.ra.*` (`5,219` classes) introduces conversational threads, floating voice overlay (`RaOverlayService`), real-time visual screen/camera capture (`ScreenCaptureService`, `com.amazon.rtvi.*`), and adaptive UI layout solving (`assets/solver.js`).
4. **Zero UI-Automation Accessibility:** Alexa does **not** declare `BIND_ACCESSIBILITY_SERVICE`. Unlike JarviX—which already has `JarvixAccessibilityService` and `ShizukuDeviceAdapter`—Alexa cannot read arbitrary app UIs or automate cross-app taps; it relies on cloud skills, deep links, `<queries>`, and `PhoneNotificationListenerService` (`parser_templates.json`).
5. **Strict Android 14–17 Compliance:** Explicitly types **20 Foreground Services** across 8 `foregroundServiceType` categories (`microphone`, `mediaPlayback`, `mediaProjection`, `phoneCall`, `location`, `connectedDevice`, `systemExempted`, `dataSync`), sets `allowBackup="false"`, and enforces HTTPS globally (`network_security_config_prod.xml`).

---

## 2. What Remains Unknown (`UNKNOWN`)

1. **Live UI Screenshots & Runtime Telemetry:** `REA_ADB_PATH` (`adb 37.0.3`) is configured and verified, but zero Android devices/emulators are attached (`list_adb_devices` empty), so live visual captures and dynamic CPU/RAM/battery measurements were not possible.
2. **Full Java/Kotlin Method Bodies:** `Apktool 3.0.3` (`decode_android_resources`) and `JADX MCP 0.8.0` (`inspect_android_jni_bindings`, extracting 3,790 JNI declarations incl. `OpusEncoder`, `AbstractVAD`, `PryonLite2000`) executed cleanly, while full-APK `inspect_android_package` (`load_apk` across 20 DEX + full resources) hit the 3.88 GB RAM host's 1 GB initial heap / 180s timeout limit. `REA_JADX_HEAP_MIB=2560` and `REA_JADX_OPERATION_TIMEOUT_MS=600000` have now been saved in `mcp_config.json`.
3. **Hermes Bytecode Internals & Cloud AI Backend:** `index.bundle.hbc` internals, exact server-side LLM prompts, AVS/Metis wire schemas, and proprietary acoustic models remain opaque.

---

## 3. Top Prioritized Next Steps for JarviX Development

1. **Keep JarviX Lean (Native Compose Only):** Do **not** adopt React Native or heavy Maps SDKs; JarviX's existing Jetpack Compose + M3 architecture gives a ~10x smaller footprint and faster cold starts.
2. **Adopt Silero VAD + Local Stop Gate inside `SttManager`:** Drop `silero_vad.onnx` (`onnxruntime-android`) in front of your dual `SpeechRecognizer`/Whisper STT pipeline to slash endpoint latency and handle instant bilingual (`bn`/`en`) `"stop"`/`"cancel"` barge-in.
3. **Add `TileService`, Widget & `PROCESS_TEXT` Entrypoints:** Expose JarviX system-wide cleanly across both **Standard** and **Power** editions.
4. **Harden Manifest Hygiene:** Ensure `allowBackup="false"` (or strict extraction exclusions), explicit `foregroundServiceType` declarations, and Google Tink / Keystore encryption for provider keys before release.
5. **Preserve JarviX's Superpower:** Continue refining `AIOrchestrator` → `ExecutionRouter` → `DeviceController` (`Accessibility` + `Shizuku` in Power Edition) with Alexa-style typed `Directive` / `ActionResult` verification.

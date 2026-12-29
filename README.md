# Jarvis

Android AI assistant with two build editions:
- **Standard (`standard`)**: Play-safe assistant featuring chat, voice (Android-native STT/TTS & wake word), alarms/timers/volume/flashlight, web search, maps navigation, media playback, local/weather context, and voice dialing with call-guard safety.
- **Power (`power`)**: Full Phone Agent edition (distributed separately) adding Accessibility/Shizuku automation, overlay controls (`Drive` / `Guide` / `Dry-Run`), and manual CAPTCHA/2FA handover with strict banking/payment safety guardrails.

## Repository Docs
- [JARVIX_IMPLEMENTATION_MASTER_ROADMAP.md](JARVIX_IMPLEMENTATION_MASTER_ROADMAP.md) — Active phased roadmap and locked architecture decisions.
- [JARVIX_CURRENT_STATE_AND_REGRESSION_BASELINE.md](JARVIX_CURRENT_STATE_AND_REGRESSION_BASELINE.md) — Phase 0 build, test, APK, manifest, and safety baseline (`c832b48`).

## Local Android Build (Windows PowerShell)
```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleStandardDebug assemblePowerDebug
.\gradlew.bat testStandardDebugUnitTest testPowerDebugUnitTest
```

## Requirements
- Android Studio with bundled JBR (Java 17/21)
- Android SDK (`minSdk = 26`, `targetSdk = 37`, `compileSdk = 37`)
- **Wake word:** `"Hey Jarvis"` (`openWakeWord` + Silero VAD + media-active guard).

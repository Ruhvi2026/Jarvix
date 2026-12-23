# JarviX — Android Studio Master Execution Guide (Old / Small AI Model Playbook)

এই ডকুমেন্টটি আপনার **Android Studio Master Playbook**।  
এখানে স্পষ্টভাবে বলা আছে: **কোন সময়ে [`JARVIX_DEVELOPMENT_GUIDES/`](./JARVIX_DEVELOPMENT_GUIDES/00_INDEX.md) ফোল্ডারের কোন Markdown ফাইলটি নেবেন**, সেই ধাপে **Android Studio-তে ঠিক কোন কোন Kotlin/XML ফাইল খুলবেন (বা AI-কে দেবেন)**, এবং একটি **পুরনো বা ছোট AI মডেল ("purano model")** ব্যবহার করেও কীভাবে কোনো কোড না ভেঙে ধাপে ধাপে JarviX সম্পূর্ণ করবেন।

---

## ১. পুরনো AI মডেল নিয়ে কাজ করার ৫টি গোল্ডেন নিয়ম (অবশ্যই মানুন)

পুরনো বা ছোট মডেলের কনটেক্সট উইন্ডো ছোট হয় এবং একসাথে অনেক বড় কাজ দিলে সেগুলো মেথড ভুলে যায়, নতুন ভুয়া লাইব্রেরি বানিয়ে দেয়, অথবা পুরনো ফিচার ডিলিট করে ফেলে। তাই প্রতিটি ধাপে নিচের নিয়মগুলো মানুন:

1. **একটি Sub-Step = একটি সম্পূর্ণ নতুন AI Chat (`New Chat`):**  
   প্রতিটি ধাপ (`Step 2A`, `Step 2B`, `Step 4A`, `Step 4B`...) শুরু করার আগে Android Studio AI-তে **নতুন চ্যাট** খুলুন। আগের ধাপের লম্বা চ্যাট কনটেক্সট বয়ে নেবেন না।
2. **শুধুমাত্র টেবিলে লেখা ফাইলগুলোই Attach / Open করুন:**  
   পুরো প্রজেক্ট একসাথে মডেলকে দেবেন না। নিচের মাস্টার টেবিলে যে ২–৫টি ফাইল বলা আছে, কেবল সেগুলোই খুলুন।
3. **পুরনো ঐতিহাসিক প্ল্যানিং ফাইল মডেলকে দেখাবেন না:**  
   রুটে থাকা `JARVIX_BUG_AUDIT_AND_REMEDIATION.md`, `JARVIX_HYBRID_AI_STT_INTEGRATION_PLAN.md`, এবং `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md` পুরনো কমিট (`3f3214d`) থেকে তৈরি। কমিট `dffa773`-তে সেইগুলোর বেশিরভাগ ইতিমধ্যেই কোডে চলে এসেছে। ওগুলো দেখালে পুরনো মডেল বিভ্রান্ত হয়ে কোড নষ্ট করবে!
4. **প্রতিটি Sub-Step-এর শুরুতে নিচের Safety Preamble পেস্ট করুন:**  
   প্রতিটি ধাপের Copy-Paste Prompt দেওয়ার আগে এই ৪ লাইনের গার্ডরেলটি জুড়ে দিন:
   ```text
   IMPORTANT ENVIRONMENT FACTS:
   - Existing codebase uses AGP 9.5.3, Kotlin 2.2.10, minSdk 26, compileSdk 37, Compose Navigation 3, Room 2.8.4, MediaPipe tasks-genai 0.10.35.
   - Do NOT introduce Hilt/Dagger unless explicitly instructed. Do NOT output `// ... existing code ...` placeholders — write complete runnable code for only the edited functions/files.
   - Preserve all existing public signatures, CallStateMonitor safety, EncryptedSecretsStore encryption, and existing unit tests.
   ```
5. **প্রতিটি ধাপের পর সাথে সাথে টেস্ট রান করুন (এক ধাপও স্কিপ করবেন না):**  
   Android Studio-তে প্রথমে **Gradle JDK = Android Studio JBR** সেট করুন (`File -> Settings -> Build Tools -> Gradle -> Gradle JDK -> jbr`)। আর টার্মিনালে টেস্ট চালাতে সবসময় এই কমান্ড ব্যবহার করুন:
   ```powershell
   $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
   .\gradlew.bat :app:testDebugUnitTest --console=plain
   ```
   টেস্ট `BUILD SUCCESSFUL` না হওয়া পর্যন্ত পরের ধাপে যাবেন না এবং Git commit করবেন না।

---

## ২. Master Execution Roadmap — কখন কোন Markdown ও কোন File নেবেন

> **ব্যবহারবিধি:** উপরে থেকে নিচে ক্রমানুসারে কাজ করুন। **"কখন নেবেন"** কলামের পূর্বশর্ত মিললে তবেই **"গাইড Markdown"** খুলুন এবং তার পাশে লেখা **"Android Studio Target Files"**-গুলো ওপেন করে মডেলকে প্রম্পট দিন।

| ক্রম | কখন নেবেন (Trigger / Prerequisite) | গাইড Markdown (Guide File) | Android Studio-তে কোন Source Files খুলবেন / AI-কে দেবেন | মূল কাজ ও Verify কমান্ড |
| :---: | :--- | :--- | :--- | :--- |
| **1** | **সবার আগে (শুরুতে)** — বর্তমানে ১৫টি আনকমিটেড ফাইল আছে | [`01_GIT_CLEANUP_AND_SAFETY_BASELINE.md`](./JARVIX_DEVELOPMENT_GUIDES/01_GIT_CLEANUP_AND_SAFETY_BASELINE.md) | কোনো AI মডেল লাগবে না। শুধু `.gitignore` এবং Android Studio Terminal খুলুন | বেসলাইন ১৪৪টি টেস্ট যাচাই, `backup/pre-refactor-checkpoint` ও `refactor/v2-production-ready` ব্রাঞ্চ বানানো ও কমিট করা |
| **2A** | Phase 1-এ ১৪৪টি টেস্ট পাস ও Git সেফ কমিট হওয়ার পর | [`02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md`](./JARVIX_DEVELOPMENT_GUIDES/02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md) *(Step 2A)* | • `service/WakeWordService.kt`<br>• `service/JarvixTileService.kt`<br>• `AndroidManifest.xml` | `startForeground()` ক্র্যাশ ফিক্স + Android 10–15+ BAL-safe Wake Word লঞ্চ নোটিফিকেশন |
| **2B** | Step 2A কম্পাইল ও টেস্ট পাস হওয়ার পর | [`02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md`](./JARVIX_DEVELOPMENT_GUIDES/02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md) *(Step 2B)* | • `res/xml/data_extraction_rules.xml`<br>• `res/xml/backup_rules.xml`<br>• `data/datastore/EncryptedSecretsStore.kt` *(read-only)*<br>• `device/tools/CommunicationToolsAdapter.kt` | `jarvix_secrets.preferences_pb` ব্যাকআপ এক্সক্লুশন + SIM handle safety + SMS `sentIntent` + টেস্ট + Commit |
| **3A** | Phase 2-এর পর (STT & Secrets ওয়্যারিং) | [`03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md`](./JARVIX_DEVELOPMENT_GUIDES/03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md) *(Step 3A)* | • `data/datastore/EncryptedSecretsStore.kt`<br>• `data/datastore/SystemMemoryDataStore.kt`<br>• `device/stt/WhisperSttProvider.kt`<br>• `device/stt/SttManager.kt`<br>• `device/adapter/MobileRunBridgeAdapter.kt`<br>• `MainActivity.kt` *(শুধু lines 158–268, 1493–1601, 2670–2686)* | `WhisperSttProvider` DataStore/Settings UI ওয়্যারিং ও `MobileRunBridgeAdapter` সংযোগ |
| **3B** | Step 3A পাস হওয়ার পর | [`03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md`](./JARVIX_DEVELOPMENT_GUIDES/03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md) *(Step 3B)* | • `device/adapter/AppiumRemoteAdapter.kt`<br>• `app/src/test/.../WhisperSttProviderTest.kt` | `@Deprecated AppiumRemoteAdapter` অপসারণ + ডাইনামিক Whisper টেস্ট + Commit |
| **4A** | Phase 3 শেষ হওয়ার পর (`MainActivity.kt` ভাঙা শুরু — **Mini-Step 1**) | [`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`](./JARVIX_DEVELOPMENT_GUIDES/04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md) *(Step 4A)* | • `MainActivity.kt` *(lines 120–290, 2665–2700)*<br>• নতুন: `ui/navigation/Routes.kt` ও `di/JarvixContainer.kt` | `Routes` ও ম্যানুয়াল DI `JarvixContainer` আলাদা করা (UI এখনো `MainActivity`-তেই থাকবে) + Test |
| **4B** | Step 4A গ্রিন টেস্ট হওয়ার পর (**Mini-Step 2**) | [`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`](./JARVIX_DEVELOPMENT_GUIDES/04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md) *(Step 4B)* | • `MainActivity.kt` *(lines 407–482)*<br>• নতুন: `ui/dashboard/DashboardScreen.kt` | শুধু `DashboardScreen` সরানো + Test |
| **4C** | Step 4B গ্রিন টেস্ট হওয়ার পর (**Mini-Step 3**) | [`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`](./JARVIX_DEVELOPMENT_GUIDES/04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md) *(Step 4C)* | • `MainActivity.kt` *(lines 484–1158)*<br>• নতুন: `ui/chat/ChatBubbleRow.kt` ও `ui/chat/ChatScreen.kt` | `ChatScreen` + `ChatBubbleRow` সরানো (`SpokenReplyMode`, `callActive`, 3s follow-up সংরক্ষণ করে) + Test |
| **4D** | Step 4C গ্রিন টেস্ট হওয়ার পর (**Mini-Step 4**) | [`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`](./JARVIX_DEVELOPMENT_GUIDES/04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md) *(Step 4D)* | • `MainActivity.kt` *(বাকি `SettingsScreen` ও `ProviderHealthStatusRow`)*<br>• নতুন: `ui/settings/SettingsScreen.kt` | `SettingsScreen` ও প্রিভিউ সরানো + `MainActivity.kt` ~২০০ লাইনে নামানো + Commit |
| **5A** | `MainActivity` আলাদা হয়ে গেলে (অডিও কোয়ালিটি আপগ্রেড) | [`05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md`](./JARVIX_DEVELOPMENT_GUIDES/05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md) *(Step 5A)* | • `device/tts/TtsManager.kt`<br>• `device/audio/AssistantEarconPlayer.kt`<br>• `device/audio/CallStateMonitor.kt`<br>• `di/JarvixContainer.kt`<br>• `service/WakeWordService.kt` | `AudioFocusHelper` (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) + `AssistantEarconPlayer` থেকে raw Thread অপসারণ |
| **5B** | Step 5A পাস হওয়ার পর | [`05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md`](./JARVIX_DEVELOPMENT_GUIDES/05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md) *(Step 5B)* | • `domain/intent/IntentClassifier.kt`<br>• `domain/intent/VoiceCommandNormalizer.kt`<br>• `orchestrator/AIOrchestrator.kt` *(lines 246–355, 1175–1193)*<br>• `ui/chat/ChatScreen.kt` | `ExitIntentGate` (EN/BN/Banglish `"stop"`/`"থামো"`/`"বন্ধ করো"`) + মিথ্যা ট্রিগার রোধের টেস্ট + Commit |
| **6A** | Phase 5 শেষ হলে (Alexa-style Wake Word & Audio Pipeline — পার্ট ১) | [`06_OFFLINE_KWS_WAKEWORD_AND_VAD.md`](./JARVIX_DEVELOPMENT_GUIDES/06_OFFLINE_KWS_WAKEWORD_AND_VAD.md) *(Step 6A)* | • `device/wake/WakeWordEngine.kt`<br>• `device/stt/WhisperSttProvider.kt` *(RealAudioRecorderAdapter রেফারেন্স)* | `PreRollRingBuffer` (2s 16kHz PCM) + `AudioCaptureManager` (`AcousticEchoCanceler` / `NoiseSuppressor`) + Test |
| **6B** | Step 6A পাস হওয়ার পর (`silero_vad.onnx` থাকলে ভালো) | [`06_OFFLINE_KWS_WAKEWORD_AND_VAD.md`](./JARVIX_DEVELOPMENT_GUIDES/06_OFFLINE_KWS_WAKEWORD_AND_VAD.md) *(Step 6B)* | • `gradle/libs.versions.toml`<br>• `app/build.gradle.kts`<br>• `device/audio/AudioCaptureManager.kt` | `onnxruntime-android` যোগ + `SileroVadDetector` + `EnergyFallbackVadDetector` + Test |
| **6C** | Step 6B পাস হওয়ার পর | [`06_OFFLINE_KWS_WAKEWORD_AND_VAD.md`](./JARVIX_DEVELOPMENT_GUIDES/06_OFFLINE_KWS_WAKEWORD_AND_VAD.md) *(Step 6C)* | • `device/wake/WakeWordEngine.kt`<br>• `service/WakeWordService.kt`<br>• `device/audio/AudioCaptureManager.kt`<br>• `device/audio/VadDetector.kt`<br>• `data/datastore/SystemMemoryDataStore.kt` | `VadGatedWakeWordEngine` + প্লাগেবল `KeywordSpotterEngine` + সেফ টগল + Test + Commit |
| **7A** | Phase 6 শেষ হলে (Local LLM UX & Cache Safety) | [`07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md`](./JARVIX_DEVELOPMENT_GUIDES/07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md) *(Step 7A)* | • `domain/provider/LocalOnDeviceLlmProvider.kt`<br>• `ui/settings/SettingsScreen.kt`<br>• `app/src/test/.../LocalOnDeviceLlmProviderTest.kt` | ১০ GB মডেল কপি ক্লিনআপ, ডিস্ক সাইজ দেখানো, ও `.task`/`.litertlm` বনাম `.tflite`/`.gguf` স্পষ্ট লেবেলিং + Test |
| **7B** | Step 7A পাস হওয়ার পর | [`07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md`](./JARVIX_DEVELOPMENT_GUIDES/07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md) *(Step 7B)* | • `AndroidManifest.xml`<br>• `di/JarvixContainer.kt`<br>• `res/values/themes.xml` & `ui/theme/Theme.kt`<br>• `service/WakeWordService.kt` | `JarvixApplication` + `AssistantOverlayActivity` (`ASSIST`, `PROCESS_TEXT`, Alexa-style স্টেট পিল) + Commit |
| **8A** | অ্যাপ ফিচার সম্পূর্ণ রেডি হলে (Play Store vs Power APK বিভাজন — পার্ট ১) | [`08_STANDARD_VS_POWER_EDITION_FLAVORS.md`](./JARVIX_DEVELOPMENT_GUIDES/08_STANDARD_VS_POWER_EDITION_FLAVORS.md) *(Step 8A)* | • `app/build.gradle.kts`<br>• `app/src/main/AndroidManifest.xml`<br>• নতুন: `app/src/power/AndroidManifest.xml` | `standard` ও `power` Gradle `productFlavors` + Accessibility/Shizuku/Call/SMS ম্যানিফেস্ট `power`-এ আলাদা করা |
| **8B** | Step 8A Gradle Sync সফল হওয়ার পর | [`08_STANDARD_VS_POWER_EDITION_FLAVORS.md`](./JARVIX_DEVELOPMENT_GUIDES/08_STANDARD_VS_POWER_EDITION_FLAVORS.md) *(Step 8B)* | • `di/JarvixContainer.kt`<br>• `ui/onboarding/OnboardingScreen.kt`<br>• `ui/dashboard/DashboardScreen.kt`<br>• `ui/settings/SettingsScreen.kt` | `EditionExecutionFactory` (standard vs power) + `BuildConfig.IS_POWER_EDITION` UI গেটিং + উভয় ফ্লেভার টেস্ট ও বিল্ড + Commit |

---

## ৩. Alexa রিসার্চ থেকে কোন ডকুমেন্ট কখন কাজে লাগবে (Optional Reference Map)
পুরনো AI মডেলকে পুরো `JARVIX_ALEXA_REVERSE_ENGINEERING/` দেবেন না—তবে আপনি নিজে ডিজাইন বোঝার জন্য বা নির্দিষ্ট প্রম্পটে রেফারেন্স দিতে নিচের ম্যাপিং ব্যবহার করতে পারেন:
- **Wake Word, VAD, Audio Handoff (Phase 5 & 6):** [`06_VOICE_ASSISTANT_ANALYSIS.md`](./JARVIX_ALEXA_REVERSE_ENGINEERING/06_VOICE_ASSISTANT_ANALYSIS.md) ও [`07_SPEECH_TO_TEXT_AND_TEXT_TO_SPEECH.md`](./JARVIX_ALEXA_REVERSE_ENGINEERING/07_SPEECH_TO_TEXT_AND_TEXT_TO_SPEECH.md)
- **Foreground Services, BAL & Battery Rules (Phase 2 & 7):** [`09_PERMISSIONS_AND_BACKGROUND_SERVICES.md`](./JARVIX_ALEXA_REVERSE_ENGINEERING/09_PERMISSIONS_AND_BACKGROUND_SERVICES.md)
- **Bottom Sheet Overlay & UX States (Phase 7):** [`04_SCREEN_AND_UI_UX_ANALYSIS.md`](./JARVIX_ALEXA_REVERSE_ENGINEERING/04_SCREEN_AND_UI_UX_ANALYSIS.md)
- **Feature Adoption & Play Compliance (Phase 8):** [`18_JARVIX_FEATURE_ADOPTION_MATRIX.md`](./JARVIX_ALEXA_REVERSE_ENGINEERING/18_JARVIX_FEATURE_ADOPTION_MATRIX.md) ও [`20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md`](./JARVIX_ALEXA_REVERSE_ENGINEERING/20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md)

---

## ৪. পুরনো AI মডেল আটকে গেলে / ভুল করলে করণীয় (Recovery Playbook)

পুরনো মডেল কোড ভেঙে দিলে আতঙ্কিত হবেন না—প্রতিটি ধাপের আগেই আপনার Git commit থাকবে। সাথে নিচের ফিক্সিং প্রম্পটগুলো ব্যবহার করুন:

### পরিস্থিতি ১: মডেল `Unresolved reference` বা Compile Error তৈরি করেছে
এই প্রম্পট দিন:
```text
Do NOT guess APIs or rewrite unrelated classes. Here is the exact compiler error output from Gradle:
[PASTE GRADLE ERROR HERE]

Read ONLY the failing file(s) listed in the error and fix ONLY those exact lines while keeping all existing methods and tests intact.
```

### পরিস্থিতি ২: মডেল পুরনো কোনো ফাংশন বা টেস্ট ভেঙে দিয়েছে
- আগে চেক করুন কী মুছে গেছে:
  ```powershell
  git diff -- app/src/
  ```
- যদি মডেল বেশি অগোছালো করে ফেলে, এক সেকেন্ডে ওই ফাইলটি রিসেট করে আবার নতুন চ্যাটে ছোট প্রম্পট দিন:
  ```powershell
  git checkout -- app/src/main/java/com/example/jarvix/MainActivity.kt
  ```

### পরিস্থিতি ৩: বড় ফাইলে (`MainActivity.kt` / `AIOrchestrator.kt`) মডেল আউটপুট মাঝপথে থামিয়ে দিয়েছে বা `// ... rest of file` লিখেছে
কখনোই `Apply` করবেন না! নতুন করে বলুন:
```text
Stop outputting the whole file at once. Give me ONLY the new file content for `<FileName.kt>` first, or give me the exact search-and-replace diff for `<functionName>` inside `MainActivity.kt` with zero ellipsis/placeholders.
```

---

## ৫. চূড়ান্ত প্রগ্রেস ট্র্যাকার (Master Checklist)

- [ ] **Phase 1:** Baseline 144 unit tests passed & checkpoint branch committed (`01_GIT_CLEANUP_AND_SAFETY_BASELINE.md`)
- [ ] **Phase 2:** WakeWordService FGS/BAL, Backup rules & SIM/SMS fixes (`02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md`)
- [ ] **Phase 3:** Whisper STT, EncryptedSecrets & Bridge wiring (`03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md`)
- [ ] **Phase 4:** `MainActivity.kt` split into `JarvixContainer`, `Routes`, `DashboardScreen`, `ChatScreen`, `SettingsScreen` (`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`)
- [ ] **Phase 5:** `AudioFocusHelper`, `AssistantEarconPlayer` cleanup & bilingual `ExitIntentGate` (`05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md`)
- [ ] **Phase 6:** `PreRollRingBuffer`, `AudioCaptureManager`, `SileroVadDetector` & acoustic `WakeWordEngine` (`06_OFFLINE_KWS_WAKEWORD_AND_VAD.md`)
- [ ] **Phase 7:** Local LLM storage UX & `AssistantOverlayActivity` (`ASSIST` / `PROCESS_TEXT`) (`07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md`)
- [ ] **Phase 8:** `standard` vs `power` Gradle flavors & Play-safe manifest isolation (`08_STANDARD_VS_POWER_EDITION_FLAVORS.md`)

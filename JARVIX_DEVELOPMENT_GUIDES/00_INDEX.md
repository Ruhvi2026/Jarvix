# JarviX Development Guides — Index

এই ফোল্ডারে (`JARVIX_DEVELOPMENT_GUIDES/`) JarviX অ্যাপটিকে বর্তমান অবস্থা থেকে **Production-Ready, Modular এবং Alexa-Inspired Hybrid Voice Assistant** হিসেবে গড়ে তোলার ধাপে ধাপে ইন্সট্রাকশন রয়েছে।

> **গুরুত্বপূর্ণ:** আপনার হাতে কোনো **পুরনো বা ছোট AI মডেল (Android Studio Gemini / LLM)** থাকলে কীভাবে প্রতি ধাপে কোন কোন ফাইল দেবেন এবং কোন সিকোয়েন্সে এগোবেন—তার সম্পূর্ণ নির্দেশিকা মূল মাস্টার ফাইলে আছে:
> 👉 [**JARVIX_ANDROID_STUDIO_MASTER_GUIDE.md**](../JARVIX_ANDROID_STUDIO_MASTER_GUIDE.md)

---

## পুরনো পরিকল্পনার ডকুমেন্ট বিষয়ে সতর্কতা

প্রজেক্ট রুটে কিছু পুরনো প্ল্যানিং ফাইল আছে (`JARVIX_BUG_AUDIT_AND_REMEDIATION.md`, `JARVIX_HYBRID_AI_STT_INTEGRATION_PLAN.md`, `JARVIX_REMEDIATION_AND_INTEGRATION_PROMPT.md`)। ওগুলো কমিট `3f3214d`-এর সময়ে লেখা হয়েছিল। পরবর্তী কমিট `dffa773`-তে `SttManager`, `LlmAgentPlanner`, `LocalOnDeviceLlmProvider`, `EncryptedSecretsStore`, `JarvixAccessibilityService` redaction, এবং `ShizukuDeviceAdapter` `execArgs` **ইতিমধ্যেই ইমপ্লিমেন্ট হয়ে গেছে**।

**Android Studio-র AI মডেলকে কখনোই ওই পুরনো প্ল্যানিং ফাইলগুলো অ্যাক্সেস করতে দেবেন না**—শুধু এই ফোল্ডারের গাইডগুলো ও বর্তমান সোর্স ফাইল অনুসরণ করুন।

---

## ধাপসমূহের তালিকা (Execution Order)

| Phase | গাইড ফাইল | মূল উদ্দেশ্য |
| :---: | :--- | :--- |
| **Phase 1** | [`01_GIT_CLEANUP_AND_SAFETY_BASELINE.md`](./01_GIT_CLEANUP_AND_SAFETY_BASELINE.md) | আনকমিটেড চেঞ্জ সেভ করা, `.gitignore` ক্লিন করা ও ১৪৪টি ইউনিট টেস্টের বেসলাইন ভেরিফাই করা |
| **Phase 2** | [`02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md`](./02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md) | `WakeWordService` ফোরগ্রাউন্ড ক্র্যাশ ও BAL ব্লক ফিক্স, ব্যাকআপ রুল ফিক্স, SMS/SIM সেফটি |
| **Phase 3** | [`03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md`](./03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md) | `WhisperSttProvider` ও `EncryptedSecretsStore` ওয়্যার করা, `MobileRun`/`Appium` স্টাব ডিসিশন |
| **Phase 4** | [`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`](./04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md) | ২,৭০০ লাইনের `MainActivity.kt`-কে ৪টি ছোট ধাপে (`4A`–`4D`) ভেঙে আলাদা স্ক্রিন ও DI বানানো |
| **Phase 5** | [`05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md`](./05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md) | `AudioFocusRequest`, `SoundPool` ইয়ারকন, এবং তাৎক্ষণিক `"stop"/"থামো"` লোকাল Exit Gate |
| **Phase 6** | [`06_OFFLINE_KWS_WAKEWORD_AND_VAD.md`](./06_OFFLINE_KWS_WAKEWORD_AND_VAD.md) | `SpeechRecognizer` লুপ বদলে `AudioRecord` + Pre-Roll Ring Buffer + Silero VAD + অফলাইন KWS |
| **Phase 7** | [`07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md`](./07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md) | `ASSIST`/`PROCESS_TEXT` ওভারলে শিট + Local LLM কপি প্রোগ্রেস ও স্পষ্ট UI লেবেলিং |
| **Phase 8** | [`08_STANDARD_VS_POWER_EDITION_FLAVORS.md`](./08_STANDARD_VS_POWER_EDITION_FLAVORS.md) | Google Play (`standard`) বনাম ইনডিপেনডেন্ট (`power`) Gradle Flavor বিভাজন |

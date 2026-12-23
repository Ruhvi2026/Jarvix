# Phase 8 — JarviX Standard (Google Play) vs. Power Edition Flavors

**কাজের ধরন:** সোর্স সেট ও Gradle ফ্লেভার আলাদা করার কাজ—অত্যন্ত সাবধানে ধাপে ধাপে করতে হবে।  
**রেফারেন্স ডক:** [`JARVIX_STANDARD_POWER_DISTRIBUTION_PLAN.md`](../JARVIX_STANDARD_POWER_DISTRIBUTION_PLAN.md) এবং `JARVIX_ALEXA_REVERSE_ENGINEERING/20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md` (`REQ-AND-05`).  
**পূর্বশর্ত:** Phase 1–7 শেষ এবং সব ইউনিট টেস্ট পাস।

---

## মূল লক্ষ্য (Architecture Rule)
একই কোডবেস থেকে **দুটো আলাদা APK/AAB** তৈরি হবে:
1. **`standard`** (`com.example.jarvix`): Google Play-সম্মত—Chat, Hybrid LLM, Multi-STT, TTS, Wake Word, Maps/Search/Browser/Alarm intents, Memory। এখানে `JarvixAccessibilityService`, `ShizukuProvider`, `CALL_PHONE`, `SEND_SMS` ইত্যাদি সংবেদনশীল ম্যানিফেস্ট এন্ট্রি **থাকবে না**।
2. **`power`** (`com.example.jarvix.power`): ইনডিপেনডেন্ট ডিস্ট্রিবিউশন (GitHub Releases)—পুরো `AccessibilityDeviceAdapter`, `ShizukuDeviceAdapter`, ডিরেক্ট `CALL_PHONE` / `SEND_SMS` ও ক্রস-অ্যাপ UI অটোমেশন থাকবে।

---

## Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/example/jarvix/di/JarvixContainer.kt` (Phase 4-এ তৈরি)
- `app/src/main/java/com/example/jarvix/ui/onboarding/OnboardingScreen.kt`
- `app/src/main/java/com/example/jarvix/ui/settings/SettingsScreen.kt`
- `app/src/main/java/com/example/jarvix/ui/dashboard/DashboardScreen.kt`

---

## Step 8A: Gradle `productFlavors` এবং Flavor Manifest আলাদা করা

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 8A — New Chat)

```text
Configure Gradle `productFlavors` ("standard" and "power") cleanly so both editions build from one repository while isolating privileged permissions/services to `power`.
Read `app/build.gradle.kts` and `app/src/main/AndroidManifest.xml` carefully before making edits.

1. In `app/build.gradle.kts`:
   Inside `android { ... }`:
   ```kotlin
   flavorDimensions += "edition"
   productFlavors {
       create("standard") {
           dimension = "edition"
           buildConfigField("Boolean", "IS_POWER_EDITION", "false")
       }
       create("power") {
           dimension = "edition"
           applicationIdSuffix = ".power"
           versionNameSuffix = "-power"
           buildConfigField("Boolean", "IS_POWER_EDITION", "true")
       }
   }
   ```

2. Split privileged entries OUT of `app/src/main/AndroidManifest.xml` into `app/src/power/AndroidManifest.xml`:
   Move ONLY these to `app/src/power/AndroidManifest.xml`:
   - `<uses-permission android:name="android.permission.CALL_PHONE" />`
   - `<uses-permission android:name="android.permission.SEND_SMS" />`
   - `<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />`
   - `<package android:name="moe.shizuku.privileged.api" />` inside `<queries>`
   - `<service android:name="com.example.jarvix.accessibility.JarvixAccessibilityService" ... />`
   - `<provider android:name="rikka.shizuku.ShizukuProvider" ... />`
   Keep `INTERNET`, `RECORD_AUDIO`, `READ_CONTACTS`, `READ_PHONE_STATE`, `FOREGROUND_SERVICE*`, `POST_NOTIFICATIONS`, `SET_ALARM`, `MainActivity`, `AssistantOverlayActivity`, `JarvixTileService`, and `WakeWordService` in `app/src/main/AndroidManifest.xml` so both editions share core voice & assistant features.
   Note: use explicit `<uses-feature android:name="android.hardware.telephony" android:required="false" />` safely.

3. Check `Build.gradle` sync and verify NO duplicate manifest entries exist when building `power`.
```

---

## Step 8B: Edition-Specific DI (`EditionCapabilities.kt`) এবং UI Gating

### লক্ষ্য
`standard` বিল্ডে যদি `JarvixAccessibilityService` বা `ShizukuDeviceAdapter` না থাকে, তবে:
- `ExecutionRouter`-এ সেগুলো না দিয়ে `standard`-সেফ `NoOpDeviceController` (বা Intent/OfficialApi-only লেয়ার) ব্যবহার করতে হবে।
- `OnboardingScreen` (Step 2: Accessibility & Battery Optimization), `DashboardScreen` (`Accessibility/Shizuku` chips), ও `SettingsScreen` (Section 4 Diagnostics)-এ `if (BuildConfig.IS_POWER_EDITION)` চেক বসিয়ে `standard` ইউজারদের বিভ্রান্তিকর/ভুল সেটিংস বাটন লুকিয়ে ফেলতে হবে!

### Copy-Paste Prompt (Step 8B — New Chat)

```text
Create flavor source sets (`app/src/standard/java/...` and `app/src/power/java/...`) so device-control adapters are only wired in `power`, while `standard` remains clean and crash-free.

1. Define an identical helper signature in BOTH flavor directories:
   - `app/src/standard/java/com/example/jarvix/di/EditionExecutionFactory.kt`
     - `createExecutionRouter(context: Context): DeviceController` returning a safe Standard controller (or `ExecutionRouter(accessibilityAdapter = null, shizukuAdapter = null)` with no Accessibility/Shizuku calls).
     - `fun accessibilityAdapterOrNull(): AccessibilityDeviceAdapter? = null`
     - `fun shizukuAdapterOrNull(): ShizukuDeviceAdapter? = null`
   - `app/src/power/java/com/example/jarvix/di/EditionExecutionFactory.kt`
     - Creates real `AccessibilityDeviceAdapter()` + `ShizukuDeviceAdapter()` + `ExecutionRouter(...)`.

2. Update `JarvixContainer.kt` to use `EditionExecutionFactory` instead of hardcoding `AccessibilityDeviceAdapter` / `ShizukuDeviceAdapter`. (Notice: if Accessibility/Shizuku source files themselves stay in `main` or move cleanly to `power`, make sure `testStandardDebugUnitTest` and `testPowerDebugUnitTest` BOTH compile! Note: if `JarvixAccessibilityService` & `ShizukuDeviceAdapter` move to `app/src/power/`, move their unit tests like `ShizukuDeviceAdapterTest` to `app/src/testPower/` so `testStandardDebugUnitTest` compiles cleanly! If keeping classes in `main` makes shared unit testing easier at first, keep ONLY the manifest service/provider + `EditionExecutionFactory` gated initially, and document the class move as Phase 8C.)

3. Gate UI cleanly with `BuildConfig.IS_POWER_EDITION`:
   - `OnboardingScreen.kt`: skip Accessibility/Battery setup screen (step 2) automatically when `!BuildConfig.IS_POWER_EDITION`.
   - `DashboardScreen.kt`: hide `Accessibility` / `Shizuku` status chips when `!BuildConfig.IS_POWER_EDITION`.
   - `SettingsScreen.kt`: hide Accessibility / Shizuku toggles in Section 4 when `!BuildConfig.IS_POWER_EDITION`, showing instead `"Edition: Standard (Google Play Safe)"` vs `"Edition: Power"`.
```

---

## Verification (Phase 8 শেষ করার পর — উভয় ফ্লেভার অবশ্যই চেক করবেন!)
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testStandardDebugUnitTest :app:testPowerDebugUnitTest --console=plain
.\gradlew.bat :app:assembleStandardDebug :app:assemblePowerDebug --console=plain
```

কমিট করুন:
```powershell
git add -A
git commit -m "build: separate JarviX Standard and Power editions using Gradle productFlavors"
```

🎉 **সব Phase শেষ! রিয়েল অ্যান্ড্রয়েড ডিভাইস কানেক্ট করে `standardDebug` ও `powerDebug` ইনস্টল করে এন্ড-টু-এন্ড ভয়েস, Wake Word, TTS, ও Tool Execution টেস্ট করুন।**

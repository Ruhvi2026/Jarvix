# Phase 7 — System Triggers (`ASSIST` / `PROCESS_TEXT`) Overlay & Honest Local LLM UX

**AI মডেলে কাজ করার ধরন:** ২টি ছোট আলাদা চ্যাটে করুন (**Step 7A**: `LocalOnDeviceLlmProvider` কপি/UX ফিক্স; **Step 7B**: Compact `AssistantOverlayActivity` + `PROCESS_TEXT`)।  
**Alexa Research রেফারেন্স:** `JARVIX_ALEXA_REVERSE_ENGINEERING/04_SCREEN_AND_UI_UX_ANALYSIS.md`, `18_JARVIX_FEATURE_ADOPTION_MATRIX.md` (`A3`, `A4`), `20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md` (`REQ-AND-03`).

---

## Step 7A: `LocalOnDeviceLlmProvider` স্টোরেজ ও ফরম্যাট UX ফিক্স

### সমস্যা কোথায় (Verified Code Facts)
1. [SettingsScreen (`MainActivity.kt#L1797`)](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/MainActivity.kt#L1797) ইউজারকে বলে: `"Select a local model file up to 10 GB (.tflite, .gguf, .task / .litertlm)"`।
2. কিন্তু [LocalOnDeviceLlmProvider.kt#L324-L332](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/domain/provider/LocalOnDeviceLlmProvider.kt#L324-L332)-এ আসল চ্যাট ইনফারেন্স শুধু MediaPipe `.task` / `.litertlm` ফাইলে হয়; `.tflite` বা `.gguf` ফাইল শুধু হেডার ভ্যালিডেট হয়ে `[Local TFLite Validated] ... requires a MediaPipe .task / .litertlm model` স্ট্রিং রিটার্ন করে!
3. [materializeModelToLocalCache (`LocalOnDeviceLlmProvider.kt#L197-L236`)](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/domain/provider/LocalOnDeviceLlmProvider.kt#L197-L236) প্রথম চ্যাট মেসেজের সময় ১০ GB পর্যন্ত ফাইল `ctx.filesDir/local_models/`-এ কপি করে—যেখানে পুরনো ক্যাশড মডেল ডিলিট করার কোনো সীমা (cleanup) নেই।

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/domain/provider/LocalOnDeviceLlmProvider.kt`
- `app/src/main/java/com/example/jarvix/ui/settings/SettingsScreen.kt` (Phase 4-এ আলাদা করা)
- `app/src/test/java/com/example/jarvix/domain/provider/LocalOnDeviceLlmProviderTest.kt`

### Copy-Paste Prompt (Step 7A — New Chat)

```text
Fix storage management and format clarity in `LocalOnDeviceLlmProvider.kt` and `SettingsScreen.kt` without breaking existing `LocalOnDeviceLlmProviderTest` (6 tests).

1. In `LocalOnDeviceLlmProvider.kt`:
   - Inside `materializeModelToLocalCache`: BEFORE writing `targetFile`, delete any older files in `cacheDir` whose name != `targetName` so multiple multi-GB model selections never exhaust device storage!
   - Also expose `suspend fun clearLocalModelCache(): Long` (returns freed bytes) and `fun getCachedModelsSizeBytes(): Long` so Settings UI can display disk usage and let users clear cached models.
   - Change the HuggingFace browse link in Settings (previously `llama-3.2-1b-tflite`) or clearly add helper guidance in Settings UI explaining:
     - `.task` / `.litertlm` (MediaPipe GenAI / LiteRT-LM) = Full on-device chat inference
     - `.tflite` / `.gguf` = Header & integrity validation only (unless Cloud API key is set)
   - Keep `ValidationStep`, `ValidationProgressState`, `MAX_MODEL_BYTES` (10 GB), and existing public methods intact.

2. In `SettingsScreen.kt` (Local On-Device Model card):
   - Show current cached size in `local_models` (e.g. "Cached on device: X MB") + a `"Clear Local Model Cache"` button.
   - Clearly label format compatibility right under the file picker buttons so users aren't misled into downloading raw `.gguf`/`.tflite` expecting MediaPipe chat.

3. Add unit tests in `LocalOnDeviceLlmProviderTest.kt` for `isChatCapableFormat` / cache directory cleanup behavior using a temporary folder.
```

---

## Step 7B: System-Wide `AssistantOverlayActivity` (`ASSIST`, `PROCESS_TEXT`, State Pills)

### লক্ষ্য (Alexa `AlexaUIActivity` + `RaOverlayService` থেকে নেওয়া সেরা ডিজাইন)
- যেকোনো অ্যাপে টেক্সট সিলেক্ট করে **"Ask JarviX"** (`ACTION_PROCESS_TEXT`) চাপলে বা ফোন অ্যাসিস্ট্যান্ট (`ACTION_ASSIST` / Wake Word) ট্রিগার হলে পুরো অ্যাপ না খুলেই নিচে একটি দ্রুত **Material 3 Bottom Sheet Overlay** খুলবে।
- এতে পরিষ্কার স্টেট পিল থাকবে: `IDLE` → `LISTENING` → `THINKING` → `SPEAKING` / `EXECUTING` → `ERROR ("Tap to retry")`, আর Stop/Cancel বাটন থাকবে (যা `AIOrchestrator.cancelTask()` + `TtsManager.stop()` চালাবে)।

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/example/jarvix/di/JarvixContainer.kt`
- `app/src/main/java/com/example/jarvix/ui/theme/Theme.kt`
- `app/src/main/java/com/example/jarvix/service/WakeWordService.kt`

### Copy-Paste Prompt (Step 7B — New Chat)

```text
Create a lightweight transparent-theme `AssistantOverlayActivity` supporting `android.intent.action.ASSIST`, `android.intent.action.PROCESS_TEXT`, and quick voice triggers.

1. First, make `JarvixContainer` shareable cleanly across activities (e.g. an `Application` subclass `JarvixApplication` holding `val container by lazy { JarvixContainer(applicationContext) }`, registered in `AndroidManifest.xml` as `android:name=".JarvixApplication"`), so both `MainActivity` and `AssistantOverlayActivity` share the exact same `AIProviderManager`, `MemoryRepository`, `SttManager`, `TtsManager`, and `ExecutionRouter` instead of duplicating Room/DataStore/Service bindings!

2. Create `app/src/main/res/values/themes.xml` translucent overlay style `Theme.Jarvix.Overlay` (`windowIsTranslucent = true`, `windowBackground = @android:color/transparent`, `windowNoTitle = true`).

3. Create `app/src/main/java/com/example/jarvix/ui/overlay/AssistantOverlayActivity.kt`:
   - Uses `ModalBottomSheet` (Material 3) with `JarvixTheme(darkTheme = true, dynamicColor = false)`.
   - Reads `Intent.EXTRA_PROCESS_TEXT`, `JarvixTileService.EXTRA_INITIAL_COMMAND`, or `JarvixTileService.EXTRA_START_VOICE`.
   - Displays crisp state chip: `Listening…` / `Thinking…` / `Speaking…` / `Executing…` / `Failed` (with one-tap Retry & Cancel/Stop button).
   - Has `"Open Full Chat"` button launching `MainActivity` when the user wants full history.
   - Respects `CallStateMonitor.isCallActive()` before starting STT or TTS.

4. Register `AssistantOverlayActivity` in `AndroidManifest.xml`:
   - `<intent-filter>` for `android.intent.action.ASSIST` (`CATEGORY_DEFAULT`)
   - `<intent-filter>` for `android.intent.action.PROCESS_TEXT` (`CATEGORY_DEFAULT`, `<data android:mimeType="text/plain" />`)
   - Keep `MainActivity` with `MAIN` + `LAUNCHER` + `VOICE_ASSIST`.

5. Check all existing unit tests remain green.
```

---

## Verification (Phase 7 শেষ করার পর)
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --console=plain
```
কমিট করুন:
```powershell
git add -A
git commit -m "feat: improve local LLM cache/UX clarity and add ASSIST/PROCESS_TEXT AssistantOverlayActivity"
```
✅ **এরপর যান [`08_STANDARD_VS_POWER_EDITION_FLAVORS.md`](./08_STANDARD_VS_POWER_EDITION_FLAVORS.md)-এ।**

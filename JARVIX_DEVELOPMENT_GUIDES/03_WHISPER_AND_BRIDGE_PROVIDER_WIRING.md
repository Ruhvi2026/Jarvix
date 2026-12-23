# Phase 3 — Whisper STT, Encrypted Secrets & Bridge Adapters Wiring

**AI মডেলে কাজ করার ধরন:** ১টি ফোকাসড চ্যাট সেশন (প্রয়োজনে Step 3A ও 3B আলাদা করুন)।  
**পূর্বশর্ত:** Phase 2 কমপ্লিট ও সব ইউনিট টেস্ট গ্রিন।

---

## সমস্যা কোথায় (Verified Code Facts)
1. **`WhisperSttProvider` কার্যত অকেজো (Unwired):**
   - [MainActivity.kt#L2670-L2675](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/MainActivity.kt#L2670-L2675)-এ `createDefaultProviderManager(context)` রেজিস্টার করে `WhisperSttProvider()` **কোনো প্যারামিটার ছাড়া**!
   - ফলে `endpointUrl` থাকে `"https://api.openai.com/v1/audio/transcriptions"` ও `apiKey` থাকে `""`। তাই [WhisperSttProvider.kt#L378](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/stt/WhisperSttProvider.kt#L378)-এ `isAvailable()` সবসময় `false` রিটার্ন করে।
   - আবার [MainActivity.kt#L160-L162](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/MainActivity.kt#L160-L162)-এ `SttManager(providers = providerManager.getSttProviders())` বানানো হয়েছে—তাই Settings থেকে Whisper URL বা API Key কনফিগার করার কোনো UI বা DataStore ওয়্যারিং না থাকায় ইউজার Whisper সিলেক্ট করলেও সেটি কাজ করে না।
2. **`EncryptedSecretsStore`-এর দুটি API Key Flow অব্যবহৃত:**
   - [EncryptedSecretsStore.kt#L96-L116](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/data/datastore/EncryptedSecretsStore.kt#L96-L116)-এ `whisperApiKeyFlow`, `setWhisperApiKey()`, `mobileRunApiKeyFlow`, এবং `setMobileRunApiKey()` অলরেডি বানানো আছে। কিন্তু [SystemMemoryDataStore.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/data/datastore/SystemMemoryDataStore.kt) শুধু `cloudApiKeyFlow` এক্সপোজ করে, বাকি দুটি কোথাও ব্যবহারই হয়নি।
3. **মৃত / অসম্পূর্ণ Remote Adapters:**
   - [MobileRunBridgeAdapter.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/adapter/MobileRunBridgeAdapter.kt) পুরো অ্যাপে কোথাও instantiate করা হয়নি (`ExecutionRouter` চতুর্থ টায়ারে এটি নিতে পারলেও `MainActivity.kt#L180` শুধু `accessibilityAdapter` ও `shizukuAdapter` পাস করে)।
   - [AppiumRemoteAdapter.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/adapter/AppiumRemoteAdapter.kt) `@Deprecated` এবং `isAvailable() = false` অবস্থায় পড়ে আছে।

---

## Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/data/datastore/EncryptedSecretsStore.kt`
- `app/src/main/java/com/example/jarvix/data/datastore/SystemMemoryDataStore.kt`
- `app/src/main/java/com/example/jarvix/device/stt/WhisperSttProvider.kt`
- `app/src/main/java/com/example/jarvix/device/stt/SttManager.kt`
- `app/src/main/java/com/example/jarvix/device/adapter/MobileRunBridgeAdapter.kt`
- `app/src/main/java/com/example/jarvix/MainActivity.kt` (শুধু Lines `158-268`, Lines `1195-1305` এবং Lines `2670-2686` উল্লেখ করুন)

---

## Step 3A: DataStore + Whisper & MobileRun Live Sync

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 3A)

```text
Implement proper DataStore persistence and live sync for Whisper STT (and MobileRun Bridge settings if kept). Read SystemMemoryDataStore.kt, EncryptedSecretsStore.kt, WhisperSttProvider.kt, and MainActivity.kt lines 245-268 first.

REQUIREMENTS:
1. In `SystemMemoryDataStore.kt`:
   - Add preference keys:
     - `WHISPER_ENDPOINT_URL = stringPreferencesKey("whisper_endpoint_url")` (default `WhisperSttProvider.DEFAULT_ENDPOINT_URL`)
     - `WHISPER_MODEL_NAME = stringPreferencesKey("whisper_model_name")` (default `WhisperSttProvider.DEFAULT_MODEL`)
     - `MOBILERUN_BRIDGE_URL = stringPreferencesKey("mobilerun_bridge_url")` (default `""`)
   - Expose flows:
     - `whisperEndpointUrlFlow: Flow<String>`
     - `whisperModelNameFlow: Flow<String>`
     - `whisperApiKeyFlow: Flow<String> = encryptedSecrets.whisperApiKeyFlow`
     - `mobileRunBridgeUrlFlow: Flow<String>`
     - `mobileRunApiKeyFlow: Flow<String> = encryptedSecrets.mobileRunApiKeyFlow`
   - Add suspend setters: `setWhisperEndpointUrl`, `setWhisperModelName`, `setWhisperApiKey`, `setMobileRunBridgeUrl`, `setMobileRunApiKey` delegating secret keys to `encryptedSecrets`.

2. In `MainActivity.kt` (right next to the existing `LaunchedEffect(memoryRepository, providerManager)` at lines 249-267 that syncs `CloudGatewayLlmProvider`):
   - Observe `whisperEndpointUrlFlow`, `whisperApiKeyFlow`, `whisperModelNameFlow` and apply them live to the registered `WhisperSttProvider` instance in `providerManager.getSttProviders()`:
     ```kotlin
     providerManager.getSttProviders()
         .filterIsInstance<WhisperSttProvider>()
         .firstOrNull()
         ?.apply {
             endpointUrl = url
             apiKey = key
             model = modelName
         }
     ```
   - Notice: because `SttManager` in `MainActivity.kt` wraps `providerManager.getSttProviders()`, mutating the same `WhisperSttProvider` instance updates both `providerManager` diagnostics AND `SttManager` recognition automatically.

3. Check `MobileRunBridgeAdapter.kt`: either instantiate `MobileRunBridgeAdapter()` in `MainActivity.kt`, pass it as `mobileRunBridgeAdapter = ...` into `ExecutionRouter(...)`, and sync `mobileRunBridgeUrlFlow` + `mobileRunApiKeyFlow` to it, OR leave a clear comment and do NOT instantiate until Step 3B UI is added. (Prefer wiring it cleanly!)

4. In `SettingsScreen` (`MainActivity.kt`, right after Section 1 STT Provider Selection around line 1545):
   - Add a collapsible or compact card **"Whisper STT Configuration"** ONLY shown cleanly when Whisper is registered:
     - Endpoint URL `OutlinedTextField` (allowing remote HTTPS or local self-hosted whisper server e.g. `http://127.0.0.1:8080/inference` per `network_security_config.xml`)
     - Masked API Key `OutlinedTextField` (with visibility toggle icon, same pattern as Cloud API Key at lines 1647-1673)
     - Model name field (`whisper-1` / `base` / `large-v3`)
     - Debounced save to `dataStore` + immediate update to `WhisperSttProvider` + call `refreshDiagnostics()`.

CONSTRAINTS:
- Keep `WhisperSttProvider`'s existing `@JvmOverloads` constructor signature so all 17 tests in `WhisperSttProviderTest` keep passing without edits.
- Keep `SystemMemoryDataStore`'s existing keys and `wipeCredentialsAndSettings()`.
- Do not modify `LlmAgentPlanner`, `AIOrchestrator`, or `OnboardingScreen` in this step.
```

---

## Step 3B: Deprecated `AppiumRemoteAdapter` ও Unused Code ক্লিনআপ

### করণীয়
1. প্রজেক্ট জুড়ে সার্চ করুন `AppiumRemoteAdapter` কোথাও টেস্ট বা মেইন কোডে রেফারেন্স আছে কি না (`Edit → Find → Find in Files`)।
2. যদি কোথাও ব্যবহৃত না থাকে, তবে পুরনো মডেলকে বলুন `AppiumRemoteAdapter.kt` ডিলিট করতে (অথবা `ExecutionRouterTest` শুধু রিমোট অ্যাডাপ্টার মক করে থাকলে সেটা প্রভাবিত না হয় তা নিশ্চিত করুন)।

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 3B)

```text
Check all usages of `AppiumRemoteAdapter` across `app/src/main` and `app/src/test`.
If zero files depend on `AppiumRemoteAdapter`, delete `app/src/main/java/com/example/jarvix/device/adapter/AppiumRemoteAdapter.kt` (Git history preserves it).
Do NOT delete `MobileRunBridgeAdapter.kt`, `ShizukuDeviceAdapter.kt`, or `AccessibilityDeviceAdapter.kt`.
Also add unit tests in `WhisperSttProviderTest.kt` or a new `DataStoreSecretsTest` verifying that `WhisperSttProvider` updates availability dynamically when `endpointUrl` / `apiKey` are mutated live after construction (e.g., local loopback URL with blank key -> available = true; openai.com URL with blank key -> available = false; openai.com URL with key -> available = true).
```

---

## Verification (Phase 3 শেষ করার পর)
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest --console=plain
```
ম্যানুয়াল চেক (Android Studio Preview বা ফোনে রান করে):
- Settings → Whisper STT কনফিগারেশনে কোনো localhost URL দিলে Provider Diagnostics-এ Whisper **Online/Available** দেখাচ্ছে কি না।

কমিট করুন:
```powershell
git add -A
git commit -m "feat: wire Whisper STT settings, EncryptedSecretsStore flows, and remove deprecated Appium stub"
```
✅ **এরপর যান [`04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md`](./04_MAINACTIVITY_DI_AND_UI_MODULARIZATION.md)-এ।**

# Phase 4 — `MainActivity.kt` (2,700 Lines) Modularization & DI Container

> ⚠️ **পুরনো মডেলের জন্য সবচেয়ে গুরুত্বপূর্ণ নিয়ম:**
> `MainActivity.kt` এখন প্রায় **২,৭০০ লাইনের** ফাইল! পুরনো AI মডেলকে **কখনোই এক চ্যাটে পুরো `MainActivity.kt` রিফ্যাক্টর করতে বলবেন না**—তাহলে মডেল মাঝপথে কোড কেটে দেবে বা Navigation/State নষ্ট করবে।
> এই ফেজকে **৪টি ছোট আলাদা ধাপে (`4A`, `4B`, `4C`, `4D`)** ভাগ করা হয়েছে। **প্রতিটি ধাপের পর Gradle বিল্ড ও টেস্ট চালিয়ে নিশ্চিত হয়ে তবে পরের ধাপে যাবেন।**

**কেন Hilt নয়, বরং Manual `JarvixContainer`?**  
প্রজেক্টটি `AGP 9.5.3` + `Kotlin 2.2.10` + `KSP 2.3.8` ব্যবহার করছে। এই পর্যায়ে Hilt যোগ করলে KSP/Dagger ভার্সন কনফ্লিক্ট ও ধীর বিল্ডের ঝুঁকি থাকে। সাধারণ Singleton/Activity-scoped **`JarvixContainer`** বানালে শূন্য বিল্ড-ওভারহেডে ঠিক একই পরিষ্কার Dependency Injection পাওয়া যায়।

---

## Step 4A: `Routes.kt` এবং `JarvixContainer.kt` তৈরি (কোনো UI মুছবেন না এখনও)

### Target Files (Create New + Update Top of `MainActivity.kt`)
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/ui/navigation/Routes.kt`
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/di/JarvixContainer.kt`
- **এডিট করুন:** `app/src/main/java/com/example/jarvix/MainActivity.kt` (শুধু Lines `120-285` ও `2670-2685`)

### Copy-Paste Prompt (Step 4A — New Chat)

```text
TASK: Extract navigation routes and manual DI container from MainActivity.kt without moving Composable screens yet.
Attach/Read MainActivity.kt lines 120-290 and lines 2665-2700.

1. Create `app/src/main/java/com/example/jarvix/ui/navigation/Routes.kt` in package `com.example.jarvix.ui.navigation`:
   Move these exact declarations from MainActivity.kt:
   - `sealed interface Route`
   - `data object OnboardingRoute : Route`
   - `data object DashboardRoute : Route`
   - `data class ChatRoute(val chatId: String = "general") : Route`
   - `data object SettingsRoute : Route`

2. Create `app/src/main/java/com/example/jarvix/di/JarvixContainer.kt` in package `com.example.jarvix.di`:
   Move `createDefaultProviderManager(context: Context? = null): AIProviderManager` and wrap all app dependencies currently constructed inside `MainActivity.onCreate` lines 157-190 into `class JarvixContainer(appContext: Context)`:
   - `val providerManager: AIProviderManager`
   - `val sttManager: SttManager`
   - `val autonomyPolicy: DefaultAutonomyPolicy`
   - `val memoryRepository: MemoryRepository`
   - `val appResolver: PackageManagerAppResolver`
   - `val accessibilityAdapter: AccessibilityDeviceAdapter`
   - `val shizukuAdapter: ShizukuDeviceAdapter`
   - `val mobileRunAdapter: MobileRunBridgeAdapter` (if wired in Phase 3)
   - `val executionRouter: ExecutionRouter`
   - `val systemToolsAdapter: SystemToolsAdapter`
   - `val communicationToolsAdapter: CommunicationToolsAdapter`
   - `val callStateMonitor: CallStateMonitor`
   - `val earconPlayer: AssistantEarconPlayer`
   - `val ttsManager: TtsManager`
   Include helper `fun attachToOrchestrator(orchestrator: AIOrchestrator)` and `fun release()` (moving the `onDispose` cleanup from `MainActivity.kt` lines 270-277 into `release()`).

3. Update `MainActivity.kt`:
   - Import `Routes.*` and `JarvixContainer` + `createDefaultProviderManager`.
   - Replace the inline dependency `remember { ... }` declarations with `val container = remember { JarvixContainer(appContext) }`.
   - Keep `DashboardScreen`, `ChatScreen`, and `SettingsScreen` inside `MainActivity.kt` for now! Only touch lines 120-290 and 2665-2685.

Verify compilation after edits.
```

**Verify Step 4A:**
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest --console=plain
```

---

## Step 4B: `DashboardScreen.kt` এক্সট্র্যাক্ট করা

### Target Files
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/ui/dashboard/DashboardScreen.kt`
- **এডিট করুন:** `app/src/main/java/com/example/jarvix/MainActivity.kt` (শুধু `DashboardScreen` @407-482)

### Copy-Paste Prompt (Step 4B — New Chat)

```text
TASK: Move ONLY `DashboardScreen` from `MainActivity.kt` (around lines 407-482) to a dedicated file.
Do NOT modify `ChatScreen`, `SettingsScreen`, `NavDisplay`, or `JarvixContainer`.

1. Create `app/src/main/java/com/example/jarvix/ui/dashboard/DashboardScreen.kt` in package `com.example.jarvix.ui.dashboard`.
2. Copy `DashboardScreen(...)` with its EXACT parameters (`accessibilityConnected`, `shizukuReady`, `accessibilityAdapter`, `shizukuAdapter`, `onNavigateToChat`, `onNavigateToSettings`) and `BuildConfig.VERSION_NAME` display.
3. Import `com.example.jarvix.ui.dashboard.DashboardScreen` in `MainActivity.kt` and remove the old definition from `MainActivity.kt`.
4. Verify no duplicate declarations remain.
```

**Verify Step 4B:** `.\gradlew.bat :app:testDebugUnitTest --console=plain`

---

## Step 4C: `ChatScreen.kt` এবং `ChatBubbleRow.kt` এক্সট্র্যাক্ট করা

### Target Files
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/ui/chat/ChatBubbleRow.kt`
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/ui/chat/ChatScreen.kt`
- **এডিট করুন:** `app/src/main/java/com/example/jarvix/MainActivity.kt` (`ChatScreen` & `ChatBubbleRow`, পূর্বে lines `484-1158`)

### Copy-Paste Prompt (Step 4C — New Chat)

```text
TASK: Move ONLY `ChatScreen` and `ChatBubbleRow` from `MainActivity.kt` into `app/src/main/java/com/example/jarvix/ui/chat/`.
CRITICAL BEHAVIOR PRESERVATION:
- Preserve `autoStartVoiceToken`, `callActive` pause/mute logic, `SpokenReplyMode` (`CONFIRMATION_LISTEN`, `FOLLOW_UP_3S`, `NONE`), `briefModeEnabled`, 3-second `followUpTimerJob`, `ERROR_SERVER_DISCONNECTED` (code 11) single retry, `DisposableEffect` cleanup, and barge-in (`toggleVoiceInput`).

1. Create `app/src/main/java/com/example/jarvix/ui/chat/ChatBubbleRow.kt` (`package com.example.jarvix.ui.chat`) containing `internal fun ChatBubbleRow(message: ChatMessage)` and any helper composables used solely inside it.
2. Create `app/src/main/java/com/example/jarvix/ui/chat/ChatScreen.kt` (`package com.example.jarvix.ui.chat`) with `ChatScreen(...)` keeping its EXACT signature (`chatId`, `orchestrator`, `providerManager`, `sttManager`, `memoryRepository`, `ttsManager`, `callStateMonitor`, `earconPlayer`, `autoStartVoiceToken`).
3. Remove `ChatScreen` and `ChatBubbleRow` from `MainActivity.kt` and import `com.example.jarvix.ui.chat.ChatScreen`.
```

**Verify Step 4C:** `.\gradlew.bat :app:testDebugUnitTest --console=plain`

---

## Step 4D: `SettingsScreen.kt` এক্সট্র্যাক্ট ও সেকশন কার্ডে বিভাজন

### Target Files
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/ui/settings/SettingsScreen.kt`
- **নতুন তৈরি করুন:** `app/src/main/java/com/example/jarvix/ui/settings/ProviderHealthStatusRow.kt` (এবং চাইলে সেকশন কার্ড ফাইল যেমন `CloudGatewaySettingsCard.kt`, `LocalModelSettingsCard.kt`)
- **এডিট করুন:** `app/src/main/java/com/example/jarvix/MainActivity.kt` (এরপর `MainActivity.kt` হবে মাত্র ~১৮০ লাইনের!)

### Copy-Paste Prompt (Step 4D — New Chat)

```text
TASK: Move `SettingsScreen`, `ProviderHealthStatusRow`, `SettingsScreenLightPreview`, and `SettingsScreenDarkPreview` from `MainActivity.kt` into `app/src/main/java/com/example/jarvix/ui/settings/SettingsScreen.kt`.

1. Preserve ALL settings sections (`SECTION 0` through `SECTION 6`, plus Whisper settings added in Phase 3), `runLocalModelValidation`, `documentLauncher`, `assistantPermissionLauncher`, `refreshDiagnostics()`, `showClearMemoryDialog`, and `showWipeAllDialog`.
2. Preserve `SettingsScreen`'s EXACT function signature so `MainActivity.kt` calls it identically.
3. Move `ProviderHealthStatusRow` into the same package (`com.example.jarvix.ui.settings`). Optionally extract large standalone cards (`CloudGatewaySettingsCard`, `LocalModelSettingsCard`) into separate files in `com.example.jarvix.ui.settings` ONLY after the plain move compiles cleanly.
4. Clean up unused Compose/material-icon imports inside `MainActivity.kt`.
```

---

## Final Verification for Phase 4
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --console=plain
```
চেক করুন: `MainActivity.kt` যেন ২০০ লাইনের আশেপাশে নেমে আসে এবং `Dashboard`, `Chat`, `Settings`, `Onboarding` প্রতিটি আলাদা ফোল্ডারে থাকে।

কমিট করুন:
```powershell
git add -A
git commit -m "refactor: extract JarvixContainer, Routes, DashboardScreen, ChatScreen, and SettingsScreen from MainActivity"
```
✅ **এরপর যান [`05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md`](./05_AUDIO_FOCUS_EARCON_AND_EXIT_GATE.md)-এ।**

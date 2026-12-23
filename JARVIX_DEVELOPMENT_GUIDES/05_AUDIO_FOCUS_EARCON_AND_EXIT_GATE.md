# Phase 5 — Audio Focus, `SoundPool` Earcons & Bilingual Exit Gate

**AI মডেলে কাজ করার ধরন:** ২টি ছোট আলাদা চ্যাটে করুন (**Step 5A**: AudioFocus + Earcons/TTS; **Step 5B**: Bilingual Exit Gate + Tests)।  
**Alexa Research রেফারেন্স:** `JARVIX_ALEXA_REVERSE_ENGINEERING/06_VOICE_ASSISTANT_ANALYSIS.md`, `18_JARVIX_FEATURE_ADOPTION_MATRIX.md` (A2, A3), `20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md` (`REQ-AUD-03`, `REQ-AUD-05`).  
**পূর্বশর্ত:** Phase 4 সম্পন্ন (বিশেষত `TtsManager`, `AssistantEarconPlayer`, `ChatScreen` আলাদা ফাইলে থাকা)।

---

## Step 5A: `AudioFocusHelper` + `SoundPool` Earcons + `TtsManager` Focus Management

### সমস্যা কোথায় (Verified Code Facts)
1. [TtsManager.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/tts/TtsManager.kt#L50-L95) সরাসরি `engine.speak(...)` চালায়, কিন্তু Android `AudioManager.requestAudioFocus(...)` ডাকে না। ফলে ইউজারের ফোনে Spotify/YouTube গান চললে JarviX তার ওপর দিয়েই কথা বলে, মিউজিক ডাক/পজ হয় না এবং কথা শেষে মিউজিক রিজিউমও হয় না।
2. [AssistantEarconPlayer.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/audio/AssistantEarconPlayer.kt#L11-L34) প্রতিটি `"ting"`/চাইম বাজানোর সময় নতুন `ToneGenerator` তৈরি করে এবং `Thread { Thread.sleep(...); tg.release() }` স্পন করে।
3. **লক্ষ্য:** `app/src/main/res/` ফোল্ডারে এখনো কোনো `raw/` ডিরেক্টরি নেই। তাই কোনো `R.raw.*` ফাইল ছাড়া প্রোগ্রামেটিকভাবে (বা optional raw fallback-সহ) কাজ করে এমন পরিষ্কার সমাধান বানানো।

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/device/audio/AssistantEarconPlayer.kt`
- `app/src/main/java/com/example/jarvix/device/audio/CallStateMonitor.kt`
- `app/src/main/java/com/example/jarvix/device/tts/TtsManager.kt`
- `app/src/main/java/com/example/jarvix/di/JarvixContainer.kt` (Phase 4-এ তৈরি)
- `app/src/main/java/com/example/jarvix/service/WakeWordService.kt`

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 5A)

```text
Implement proper Android AudioFocus handling for TTS and replace raw Thread spawning in AssistantEarconPlayer.
Read AssistantEarconPlayer.kt, TtsManager.kt, CallStateMonitor.kt, and WakeWordService.kt first.

REQUIREMENTS:
1. Create `app/src/main/java/com/example/jarvix/device/audio/AudioFocusHelper.kt` in package `com.example.jarvix.device.audio`:
   - Uses `AudioManager` and `AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)` (remember `minSdk = 26`, so `AudioFocusRequest` API 26+ is always supported without legacy fallback warnings!).
   - `AudioAttributes`: `USAGE_ASSISTANT` + `CONTENT_TYPE_SPEECH`.
   - Expose:
     - `fun requestDuckFocus(onFocusLost: () -> Unit = {}): Boolean`
     - `fun abandonFocus()`
   - Ensure thread-safety and safe exception handling.

2. Update `TtsManager.kt`:
   - Inject optional/created `AudioFocusHelper(appContext)`.
   - Before calling `engine.speak(...)`, call `audioFocusHelper.requestDuckFocus { stop() }` so background music ducks cleanly and stops JarviX if another call/app takes focus (`AUDIOFOCUS_LOSS` / `AUDIOFOCUS_LOSS_TRANSIENT`).
   - Call `audioFocusHelper.abandonFocus()` inside `onDone(...)`, `onError(...)`, `stop()`, and `release()`.
   - Preserve exact constructor compatibility (`TtsManager(context: Context, callStateMonitor: CallStateMonitor? = null)`), `CallStateMonitor` suppression, Bengali/English locale selection, and `stripMarkdownForSpeech`.

3. Refactor `AssistantEarconPlayer.kt`:
   - Keep `playWakeChime()`, `playBriefDoneChime()`, `playFollowUpEndChime()` method names intact.
   - Replace per-call `ToneGenerator` + `Thread { Thread.sleep(...) }` with a single reusable `Handler(Looper.getMainLooper())` + reused `ToneGenerator` (or single `SoundPool` loaded once from synthesized PCM/WAV chime buffer in memory/cache, or guarded single reusable `ToneGenerator` with debounced `release()` callback on Handler + `fun release()` called from `JarvixContainer.release()` and `WakeWordService.onDestroy()`).
   - Do NOT assume any `R.raw.*` files exist in `res/raw/`. Do NOT spawn raw `Thread {}` per chime!

4. Call `earconPlayer.release()` in `WakeWordService.onDestroy()` and `JarvixContainer.release()`.
```

---

## Step 5B: Bilingual `ExitIntentGate` (`"stop"`, `"cancel"`, `"থামো"`, `"বন্ধ করো"`)

### সমস্যা কোথায় (Verified Code Facts)
- [AIOrchestrator.kt#L326-L334](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/orchestrator/AIOrchestrator.kt#L326-L334)-এ শুধু `if (lower == "stop" || lower == "cancel" || lower == "থামো")` চেক করা হয় তাও কেবল তখনই যখন কোনো টাস্ক `activeStates`-এ থাকে।
- কিন্তু ইউজার যদি `"never mind"`, `"বাদ দাও"`, `"বন্ধ করো"`, `"চুপ করো"`, `"jarvis stop"` বলে যখন JarviX উত্তর পড়ছে (`TTS` চলছে) বা IDLE/Follow-up অবস্থায় আছে—তখন সেটি LLM বা প্ল্যানারে চলে যায়!

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/domain/intent/IntentClassifier.kt`
- `app/src/main/java/com/example/jarvix/domain/intent/VoiceCommandNormalizer.kt`
- `app/src/main/java/com/example/jarvix/orchestrator/AIOrchestrator.kt` (শুধু `submitTask` lines `246-355` ও `cancelTask` lines `1175-1193`)
- `app/src/main/java/com/example/jarvix/ui/chat/ChatScreen.kt` (Phase 4-এ আলাদা করা)

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 5B)

```text
Create a dedicated local, zero-latency `ExitIntentGate` modeled on Alexa's local exit classifier, covering English, Bengali, and Banglish without false positives.

1. Create `app/src/main/java/com/example/jarvix/domain/intent/ExitIntentGate.kt`:
   ```kotlin
   object ExitIntentGate {
       fun isExitCommand(input: String): Boolean
   }
   ```
   - Normalize input: lowercase, trim, remove trailing punctuation (`. ! ? ।`), strip optional wake-word prefix (`"jarvis"`, `"jarvix"`, `"hey jarvis"`, `"জারভিস"`, `"জারভিক্স"`).
   - Return `true` ONLY for exact/standalone exit phrases such as:
     - English: `"stop"`, `"cancel"`, `"quiet"`, `"silence"`, `"mute"`, `"never mind"`, `"nevermind"`, `"exit"`, `"abort"`, `"stop it"`, `"stop talking"`
     - Bengali / Banglish: `"থামো"`, `"থাম"`, `"বন্ধ করো"`, `"বন্ধ কর"`, `"চুপ করো"`, `"চুপ"`, `"বাদ দাও"`, `"থাক"`, `"বলা বন্ধ করো"`, `"thamo"`, `"bondho koro"`, `"bad dao"`, `"chup koro"`
   - IMPORTANT FALSE-POSITIVE RULE: Sentences like `"stop music in Spotify"`, `"stop timer"`, `"cancel alarm"`, `"stop by the store"`, `"open nevermind album"` MUST return `false` so real tasks still execute normally!

2. Wire `ExitIntentGate.isExitCommand(trimmedTask)` in `AIOrchestrator.kt`:
   - Inside `submitTask(task)` (lines 325-335 when `currentlyActive`), replace the hardcoded `lower == "stop" || lower == "cancel" || lower == "থামো"` check with `ExitIntentGate.isExitCommand(trimmedTask)`.
   - Also when NOT `currentlyActive` and NOT inside `pendingVoiceCall`: if `ExitIntentGate.isExitCommand(trimmedTask)` is true, append user message, reply briefly (`"Okay, stopped."`), set `ExecutionState.CANCELLED`, and emit `SpokenReplyMode.NONE` WITHOUT calling `LlmAgentPlanner` or `LlmProvider`!

3. Wire into `ChatScreen.kt`:
   - When STT `onFinalResult` or `onPartialResult` receives speech matching `ExitIntentGate.isExitCommand(...)` while `isSpeaking == true`, immediately call `ttsManager?.stop()`, set `isSpeaking = false`, and submit/cancel cleanly so barge-in works smoothly.

4. Create `app/src/test/java/com/example/jarvix/domain/intent/ExitIntentGateTest.kt` testing all positive EN/BN/Banglish phrases AND negative false-positive commands (`"cancel alarm"`, `"stop music"`, `"stop by the market"`).
```

---

## Verification (Phase 5 শেষ করার পর)
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest --console=plain
```
কমিট করুন:
```powershell
git add -A
git commit -m "feat: add AudioFocusHelper, lifecycle-safe earcons, and bilingual ExitIntentGate"
```
✅ **এরপর যান [`06_OFFLINE_KWS_WAKEWORD_AND_VAD.md`](./06_OFFLINE_KWS_WAKEWORD_AND_VAD.md)-এ।**

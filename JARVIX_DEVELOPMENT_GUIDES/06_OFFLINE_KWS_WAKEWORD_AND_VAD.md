# Phase 6 — Acoustic Wake-Word Engine, Pre-Roll Ring Buffer & Silero VAD

**কাজের গুরুত্ব:** Alexa রিভার্স ইঞ্জিনিয়ারিং থেকে পাওয়া সবচেয়ে গুরুত্বপূর্ণ আপগ্রেড।  
**Alexa Research রেফারেন্স:** `JARVIX_ALEXA_REVERSE_ENGINEERING/06_VOICE_ASSISTANT_ANALYSIS.md`, `07_SPEECH_TO_TEXT_AND_TEXT_TO_SPEECH.md`, `18_JARVIX_FEATURE_ADOPTION_MATRIX.md` (`A1`, `B1`), `19_JARVIX_TECHNICAL_RECOMMENDATIONS.md` (`WakeWordIndices` Pre-Roll Ring Buffer)।  
**AI মডেলে কাজ করার ধরন:** ৩টি ছোট স্টেপে ভাগ করে করুন (**6A**: Pre-Roll Ring Buffer + `AudioCaptureManager` + `VadDetector` ইন্টারফেস; **6B**: ONNX Runtime / Silero VAD ইন্টিগ্রেশন; **6C**: Acoustic `WakeWordEngine` + `WakeWordService` সুইচ)।

---

## কেন এই আপগ্রেড দরকার? (Verified Current Problem)
- বর্তমানে [AndroidKeywordWakeWordEngine](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/wake/WakeWordEngine.kt#L68-L297) `android.speech.SpeechRecognizer`-কে লুপে চালিয়ে প্রতি `350–400ms` পরপর রিস্টার্ট করে। এতে ফোনের স্পিকারে মাইক-বিপ শব্দ হয়, ব্যাটারি দ্রুত শেষ হয় এবং অনেক OEM (Xiaomi/Samsung) ব্যাকগ্রাউন্ড `SpeechRecognizer` ব্লক করে দেয়।
- [WakeWordEngine.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/wake/WakeWordEngine.kt#L11-L29)-এর কমেন্টেই লেখা আছে এটি যেন পরে `Sherpa-ONNX / openWakeWord ONNX` দিয়ে বদলানো যায়!

---

## Step 6A: `PreRollRingBuffer` + `AudioCaptureManager` (16 kHz PCM + DSP)

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/device/wake/WakeWordEngine.kt`
- `app/src/main/java/com/example/jarvix/device/stt/WhisperSttProvider.kt` (`RealAudioRecorderAdapter` কীভাবে `AudioRecord` চালায় তা দেখার জন্য)

### Copy-Paste Prompt (Step 6A — New Chat)

```text
Create a thread-safe 16kHz PCM ring buffer and reusable AudioCaptureManager modeled on Alexa's pre-roll WakeWordIndices design. Do NOT remove AndroidKeywordWakeWordEngine yet.

1. Create `app/src/main/java/com/example/jarvix/device/audio/PreRollRingBuffer.kt` in pure Kotlin (no Android imports so JVM unit tests run fast!):
   - `class PreRollRingBuffer(capacitySamples: Int)` (default 32_000 samples = 2.0 seconds at 16,000 Hz mono PCM16).
   - `fun write(samples: ShortArray, offset: Int = 0, length: Int = samples.size)`
   - `fun snapshotLastSamples(sampleCount: Int = capacitySamples): ShortArray` (chronological oldest-to-newest audio without clearing buffer, or `drainAndClear()`).
   - Thread-safe with `@Synchronized` or `ReentrantLock`.

2. Create `app/src/main/java/com/example/jarvix/device/audio/AudioCaptureManager.kt`:
   - Configures `AudioRecord` at `16000` Hz, `CHANNEL_IN_MONO`, `ENCODING_PCM_16BIT`, `MediaRecorder.AudioSource.VOICE_RECOGNITION`.
   - Attaches Android platform DSP effects (`AcousticEchoCanceler` and `NoiseSuppressor`) ONLY if `isAvailable() == true`, wrapping them safely and releasing them in `stop()`.
   - Runs reading loop on `Dispatchers.IO`, feeding frames (`512` samples = `32ms` chunks, ideal for Silero VAD!) into registered frame consumers and writing continuously into `PreRollRingBuffer`.
   - Requires `RECORD_AUDIO` check cleanly before `AudioRecord.startRecording()`.

3. Create `app/src/test/java/com/example/jarvix/device/audio/PreRollRingBufferTest.kt` testing wrap-around overflow, partial reads, chronological ordering, and empty buffer handling.
```

---

## Step 6B: `VadDetector` ইন্টারফেস + Silero VAD (ONNX Runtime)

### Model ও Dependency প্রস্তুতি (আপনি আগে ডাউনলোড করবেন)
- `onnxruntime-android` যোগ করতে হবে (`gradle/libs.versions.toml` + `app/build.gradle.kts`)।
- **ফ্রি MIT লাইসেন্স মডেল:** GitHub (`snakers4/silero-vad`) থেকে `silero_vad.onnx` (~2.2 MB) ডাউনলোড করে `app/src/main/assets/models/silero_vad.onnx` হিসেবে রাখুন। (যদি অ্যাসেট ফাইল না পাওয়া যায় তবে অ্যাপ ক্র্যাশ না করে যেন Energy-based fallback VAD ব্যবহার করে, সেই গার্ড নিচের প্রম্পটে আছে!)

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `gradle/libs.versions.toml`
- `app/build.gradle.kts`
- `app/src/main/java/com/example/jarvix/device/audio/AudioCaptureManager.kt`

### Copy-Paste Prompt (Step 6B — New Chat)

```text
Add local Voice Activity Detection (`VadDetector`) with Silero VAD ONNX support and an energy-based fallback so the app compiles and passes unit tests even when the .onnx asset is not yet bundled.

1. Update `gradle/libs.versions.toml` and `app/build.gradle.kts`:
   - Add `onnxruntime = "1.20.0"` (verify latest stable compatible version in Gradle sync) and `onnxruntime-android = { group = "com.microsoft.onnxruntime", name = "onnxruntime-android", version.ref = "onnxruntime" }`.
   - Add `implementation(libs.onnxruntime.android)` to `app/build.gradle.kts`.

2. Create `app/src/main/java/com/example/jarvix/device/audio/VadDetector.kt`:
   - Interface `VadDetector : Closeable`:
     - `fun isSpeech(pcmFrame512: ShortArray): Float` (returns speech probability `0.0f..1.0f`)
     - `fun resetState()`
   - `class EnergyFallbackVadDetector(private val rmsThreshold: Double = 650.0) : VadDetector`: pure Kotlin RMS speech scorer (works cleanly in unit tests and when model file is absent).
   - `class SileroVadDetector(context: Context, assetPath: String = "models/silero_vad.onnx") : VadDetector`:
     - Loads `OrtEnvironment` & `OrtSession` from `context.assets.open(assetPath).readBytes()` safely; exposes `fun isModelLoaded(): Boolean`.
     - If asset missing or fails to load, falls back cleanly to `EnergyFallbackVadDetector` without throwing.
     - Properly closes `OrtSession` in `close()`.

3. Create `app/src/test/java/com/example/jarvix/device/audio/EnergyFallbackVadDetectorTest.kt` verifying silence vs speech RMS probability scoring.
```

---

## Step 6C: `AcousticWakeWordEngine` & `WakeWordService` ইন্টিগ্রেশন

> ⚠️ **গুরুত্বপূর্ণ ডিসিশন নোট:** অন-ডিভাইস কাস্টম `"JarviX"` / `"Jarvis"` ওয়েক-ওয়ার্ড মডেল ছাড়া শুধু Silero VAD দিয়ে কথা শুরু/শেষ ধরলেও `"JarviX"` শব্দটা চেনা যাবে না।
> প্র্যাকটিক্যাল ওয়ে হলো:
> 1. **Option 1 (ফ্রি Open-Source):** **Sherpa-ONNX KWS** (Apache 2.0, keyword spotting — টেক্সট ফাইল দিয়ে কাস্টম `"jarvis"`/`"jarvix"` কীওয়ার্ড কনফিগার করা যায়!) অথবা **openWakeWord ONNX**।
> 2. **Option 2 (Hybrid Pipeline যদি KWS মডেল না থাকে):** `AudioCaptureManager` + `SileroVadDetector` দিয়ে শুধু **যখন মানুষ কথা বলছে (`VAD > 0.5`)** তখনই ১.৫–৩ সেকেন্ডের অডিও সেগমেন্ট ধরে ছোট ওয়ান-শট STT / KWS চালানো—তবুও বর্তমানের অন্ধ `350ms` `SpeechRecognizer` লুপের চেয়ে ব্যাটারি ও সিপিইউ অনেক কম খরচ হবে এবং কোনো মাইক-বিপ লুপ থাকবে না!

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/device/wake/WakeWordEngine.kt`
- `app/src/main/java/com/example/jarvix/service/WakeWordService.kt`
- `app/src/main/java/com/example/jarvix/device/audio/AudioCaptureManager.kt`
- `app/src/main/java/com/example/jarvix/device/audio/VadDetector.kt`
- `app/src/main/java/com/example/jarvix/data/datastore/SystemMemoryDataStore.kt`

### Copy-Paste Prompt (Step 6C — New Chat)

```text
Wire a VadGatedWakeWordEngine (and pluggable AcousticKeywordSpotter interface for Sherpa-ONNX / openWakeWord) behind the existing `WakeWordEngine` interface, keeping `AndroidKeywordWakeWordEngine` as fallback.

1. Keep `WakeWordEngine` interface (`isAvailable`, `start(onWakeChime, onCommandCaptured)`, `pause`, `resume`, `stop`) and `WakeWordMatcher` untouched in `WakeWordEngine.kt`.
2. Define a clean pluggable hook `interface KeywordSpotterEngine : Closeable`:
   - `fun feedPcmFrame(frame: ShortArray): Boolean` (returns true immediately when wake keyword fires)
   - `fun reset()`
3. Create `VadGatedWakeWordEngine(context, audioCaptureManager, vadDetector, keywordSpotter: KeywordSpotterEngine?, sttFallback: ...)` implementing `WakeWordEngine`:
   - Streams 16kHz PCM from `AudioCaptureManager` into `PreRollRingBuffer` + `VadDetector`.
   - When `keywordSpotter` detects `"JarviX"/"Jarvis"`, immediately fires `onWakeChime()`, grabs trailing speech + pre-roll buffer until `SileroVadDetector` signals end-of-speech (~800ms silence), and invokes `onCommandCaptured(...)`.
   - Respects `pause()` / `resume()` / `stop()` deterministically so `CallStateMonitor` and `WakeWordService.ACTION_PAUSE_FOR_SESSION` never collide with active chat mic!
4. Add a `WAKE_WORD_ENGINE_MODE` setting (`"legacy_speech_recognizer"` vs `"vad_acoustic"`) in `SystemMemoryDataStore` so the user can toggle safely without risking regression.
5. Add unit tests verifying `VadGatedWakeWordEngine` pause/resume state transitions and cooldown gating using a fake `KeywordSpotterEngine`.
```

---

## Verification (Phase 6 শেষ করার পর)
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest --console=plain
```
কমিট করুন:
```powershell
git add -A
git commit -m "feat: add 16kHz PreRollRingBuffer, AudioCaptureManager, Silero VAD gate, and acoustic WakeWordEngine foundation"
```
✅ **এরপর যান [`07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md`](./07_ASSISTANT_TRIGGERS_AND_LOCAL_LLM_UX.md)-এ।**

# 16 — Performance & Resource Analysis

## 1. Storage & Footprint Breakdown (`VERIFIED`)

Total bundle size installed on an `arm64-v8a` `xxxhdpi` device is **~471.6 MB compressed** (**~498+ MB uncompressed** across `base.apk` + `arm64_v8a` + `xxxhdpi`):

| Component Category | Uncompressed Size | % of App Footprint | JarviX Relevance |
| :--- | :---: | :---: | :--- |
| **DEX Code (20 files, 148,387 classes)** | **177.8 MB** | ~35.7% | Massive legacy + Compose + RN + AWS bloat; cold class-loading requires baseline profiles (`ProfileInstallReceiver` present). |
| **Hermes JS Bundles (`index.bundle.hbc` + `smartfragments.bundle.hbc`)** | **121.9 MB** | ~24.5% | Single biggest asset consumer; avoided entirely if JarviX stays pure Kotlin/Compose. |
| **Maps Native SDKs + Geoviz Fonts/Shaders** | **~70.3 MB** | ~14.1% | `libheresdk.so` (29.8 MB) + `libmapbox-maps.so` (17.8 MB) + `libmapbox-common.so` (6.6 MB) + `geoviz/` (16 MB). Two redundant map engines! |
| **ONNX Runtime (`libonnxruntime.so`) + Models** | **33.5 MB** | ~6.7% | Core ML runtime (30.6 MB) + `silero_vad_6_2.onnx` (2.22 MB) + `exit_intent_model_int8.onnx` (0.61 MB). |
| **WebRTC / PJSIP / RTC Native Libs** | **14.6 MB** | ~2.9% | VoIP/video calling & camera streaming stack. |
| **Android `res/` (Base + Density Splits)** | **~30.0 MB** | ~6.0% | 730 layouts, 1,386 drawables, 718 raw assets, 68 fonts, 140+ locales. |
| **RN / Hermes / APL / Matter / SQLCipher `.so`s** | **~33.5 MB** | ~6.7% | `libapl-jni.so` (6.35 MB), `libreactnative.so` (5.59 MB), `libsqlcipher.so` (5.53 MB), `libCHIPController.so` (3.78 MB), etc. |
| **Pryon Wake-Word + DSP + Models** | **~1.16 MB** | **0.23%** | Extremely lean! `libpryon_lite-PRL2000.so` (0.35 MB) + `libblueshift-audioprocessing.so` (0.23 MB) + `.bin` models (0.57 MB). |

---

## 2. Key Performance & Battery Design Patterns (`OBSERVED` / `INFERRED`)

1. **Lean Always-On Footprint (`:alexa` Process):** Even though the whole APK is ~470 MB, the background voice/wake-word pipeline uses tiny C++ libraries (~1.16 MB total for wake word + DSP) running inside the isolated `:alexa` process so the 118 MB React Native UI does not need to stay resident in RAM when the screen is off.
2. **Baseline Profiles (`androidx.profileinstaller.ProfileInstallReceiver`):** Pre-compiles hot startup paths in ART to mitigate the 20-DEX cold-start penalty.
3. **Standby Bucket Telemetry (`StandbyBucketMetricJobService`):** Tracks whether Android's Doze/App Standby restricts background wakeups, prompting battery exemption (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) when hands-free mode is enabled.
4. **Local Short-Circuiting:** Running Silero VAD + INT8 GRU exit-intent locally eliminates unnecessary network sockets, wake-locks, and cloud TTS round-trips on false triggers and `"stop"` commands.
5. **Contrast with JarviX:** JarviX uses pure **Jetpack Compose + Kotlin** (`Room`, `DataStore`, `SpeechRecognizer`/Whisper) without React Native (saving ~135 MB) and without dual HERE+Mapbox SDKs (saving ~70 MB). Keeping JarviX's base footprint under **25–50 MB** (or ~60–80 MB with ONNX/Whisper) will give significantly faster cold starts and lower RAM pressure.

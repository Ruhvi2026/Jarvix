# 15 — Third-Party SDKs & Dependencies Inventory

Derived from 148,387 DEX classes ([dex_summary.json](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/dex_summary.json)) and 49 native `.so` files in `split_config.arm64_v8a.apk`.

| Category | Library / SDK | Evidence (DEX / `.so`) | Purpose in Alexa |
| :--- | :--- | :--- | :--- |
| **UI & Cross-Platform** | Jetpack Compose + Material 3 | `androidx.compose.*` (20,366 classes) | Modern Alexa+ sheets, icons (`11,409` classes), Compose UI |
| | React Native + Hermes + Expo | `libreactnative.so`, `libhermes.so`, `expo.modules` (1,695), `index.bundle.hbc` | Main mobile app tabs, settings, home & device UIs |
| | Reanimated, Gesture Handler, Screens, SVG, Picker | `libreanimated.so`, `libworklets.so`, `librnscreens.so`, `libreact_codegen_rnsvg.so` | RN animations & native navigation |
| | Airbnb Lottie | `com.airbnb.*` (398 classes), 154 `.json` animations | Animated voice orb, feedback pills, spinners |
| | Glide & Fresco | `com.bumptech.glide.*` (655), `com.facebook.imagepipeline.*` | Image loading & RN Fresco transcoding |
| **AI / ML / Audio** | ONNX Runtime | `libonnxruntime.so` (30.63 MB), `libonnxruntime4j_jni.so`, `ai.onnxruntime.*` | Runs `silero_vad_6_2.onnx` and `exit_intent_model_int8.onnx` |
| | Google ML Kit / TFLite GMS | `libtensorflowlite_jni_gms_client.so`, `com.google.mlkit.*` (`barcode`) | QR/barcode scanning for Matter/device pairing |
| | Amazon Pryon Lite (PRL2000) | `libpryon_lite-PRL2000.so`, `libpryon-lite-jni.so` | Proprietary on-device "Alexa" wake-word engine |
| | WebRTC VAD / Blueshift DSP | `libblueshift-audioprocessing.so` | Acoustic DSP, FFT, Mel energies, WebRTC+DNN VAD |
| **Media & Camera** | AndroidX Media3 & ExoPlayer2 | `androidx.media3` (2,752), `exoplayer2` (1,675) | TTS playback, music streaming, camera playback |
| | AndroidX CameraX & VisionCamera | `androidx.camera` (1,623), `libVisionCamera.so` (`com.mrousavy` 265) | Camera capture for QR & RTVI |
| **Networking & Comms** | OkHttp 3, Retrofit 2, Ktor | `okhttp3`, `retrofit2`, `io.ktor` (1,047 classes) | REST, HTTP/2 streaming, WebSockets |
| | WebRTC & PJSIP (PJSUA2) | `libjingle_peerconnection_so.so`, `libpjsua2.so`, `org.webrtc` (473) | Audio/video calling, Drop-In, smart home live view |
| | AWS SDK (IoT, Cognito, S3, KMS) & Paho MQTT | `com.amazonaws` (4,397), `org.eclipse.paho.client.mqttv3` | IoT telemetry, MQTT pub/sub, cloud storage |
| **Maps & Location** | HERE Mobile SDK & Mapbox Maps SDK | `libheresdk.so` (29.81 MB), `libmapbox-maps.so` (17.83 MB), `assets/geoviz` (16 MB) | Automotive/transit navigation, home location maps |
| **Smart Home** | Matter / Project CHIP | `libCHIPController.so` (3.78 MB), `com.amazon.matter.*` | Matter device commissioning & local control |
| **Storage & Security** | SQLCipher (Zetetic) | `libsqlcipher.so` (5.53 MB), `net.zetetic.database.sqlcipher.*` | AES-encrypted local SQLite databases |
| | AndroidX Room & DataStore | `androidx.room` (253), `androidx.datastore` (732) | Local structured & preference persistence |
| | BouncyCastle & Biometric | `org.bouncycastle` (3,465), `androidx.biometric.*`, `androidx.credentials.*` (503) | Crypto primitives, biometrics, passkeys |
| **DI, Async, Serialization** | Dagger 2, Coroutines, RxJava 1 & 3 | `dagger.*`, `kotlinx.coroutines`, `io.reactivex`, `rx.internal` | Dependency injection & async pipelines |
| | Jackson, Kotlinx Serialization, Ion, Protobuf | `com.fasterxml` (1,196), `kotlinx.serialization`, `com.amazon.ion` | JSON/binary/Ion payload serialization |
| **Observability & Growth** | Bugsnag (+ NDK + Perf) & Branch.io | `libbugsnag-ndk.so`, `com.bugsnag.*` (646), `io.branch.sdk` | Crash/ANR monitoring & deep-link attribution |
| | Firebase Messaging & Google Play Services | `com.google.firebase.*`, `com.google.android.gms.*` (3,934) | FCM push, location, Matter fast commission |

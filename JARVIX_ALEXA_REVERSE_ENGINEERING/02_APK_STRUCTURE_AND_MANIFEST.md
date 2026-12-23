# 02 — APK Structure & Manifest Analysis

## 1. Container & Internal File Layout (`VERIFIED`)

Sources: REA `inspect_artifact` (`ev_3a752073...`, `ev_d87dfe62...`), `project_android_application_graph` (`ev_333120a3...`), and ZIP inventory scripts.

| Container | Entries | Uncompressed Size | Major Components |
| :--- | :---: | :---: | :--- |
| `base.apk` | 7,345 | 357.1 MB | `AndroidManifest.xml`, `resources.arsc`, 20 `.dex` files (177.8 MB), `assets/` (143.19 MB), `res/` (24.76 MB) |
| `split_config.arm64_v8a.apk` | 51 | 138.1 MB | `lib/arm64-v8a/*.so` (49 shared objects), `AndroidManifest.xml`, `stamp-cert-sha256` |
| `split_config.xxhdpi.apk` | 642 | 2.5 MB | Scaled drawables (`res/`) + `resources.arsc` (0.15 MB) |
| `split_config.xxxhdpi.apk` | 640 | 3.0 MB | Scaled drawables (`res/`) + `resources.arsc` (0.15 MB) |

### 1.1 DEX Sharding (`VERIFIED`)
`base.apk` ships **20 DEX files** (`classes.dex` through `classes20.dex`) totaling **148,387 classes** (`177.8 MB` uncompressed), confirming a massive multi-module Gradle workspace integrating Alexa core, Alexa+ (`ra`), Accessory/Wearables, Calling/Comms, Smart Home/Matter, Maps, and React Native/Expo bridges.

### 1.2 Native `.so` Inventory (`VERIFIED`)
49 ELF64 AArch64 shared libraries in `split_config.arm64_v8a.apk`:
- **AI / ML / Audio:** `libonnxruntime.so` (30.63 MB), `libonnxruntime4j_jni.so` (0.08 MB), `libtensorflowlite_jni_gms_client.so` (0.52 MB), `libpryon_lite-PRL2000.so` (0.35 MB), `libpryon-lite-jni.so` (0.01 MB), `libblueshift-audioprocessing.so` (0.23 MB).
- **Maps & Location:** `libheresdk.so` (29.81 MB), `libmapbox-maps.so` (17.83 MB), `libmapbox-common.so` (6.64 MB), `libleapfrogindoorrenderer.so` (0.42 MB).
- **Real-Time Comms & Smart Home:** `libjingle_peerconnection_so.so` (6.90 MB), `libpjsua2.so` (4.83 MB), `librtcsc-jni.so` (1.68 MB), `librtcmedia_webrtc_jni.so` (1.22 MB), `libCHIPController.so` (3.78 MB).
- **UI & JS Runtime:** `libapl-jni.so` (6.35 MB), `libreactnative.so` (5.59 MB), `libhermes.so` (2.04 MB), `libReactNative3Pmodules_noonload.so` (2.02 MB), `libReactNative1Pmodules_noonload.so` (1.42 MB), `libreanimated.so` (1.34 MB), `libexpo-modules-core.so` (1.27 MB), `libworklets.so` (0.82 MB), `libVisionCamera.so` (0.26 MB), `libalexamobilereactnative.so` (0.05 MB), plus React Native codegen/Fresco/SVG/screens/gesture libs.
- **Persistence & Telemetry:** `libsqlcipher.so` (5.53 MB), `libbugsnag-ndk.so` (1.13 MB), `libbugsnag-plugin-android-anr.so`, `libbugsnag-root-detection.so`, `libdatastore_shared_counter.so`.

---

## 2. Manifest Global Configuration (`VERIFIED`)

From [manifest_parsed.json](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_parsed.json):

```xml
<application
    android:name="com.amazon.dee.app.android.AndroidAlexaApplication"
    android:allowBackup="false"
    android:hardwareAccelerated="true"
    android:supportsRtl="true"
    android:extractNativeLibs="false"
    android:networkSecurityConfig="@xml/network_security_config"
    android:appComponentFactory="androidx.core.app.CoreComponentFactory"
    android:enableOnBackInvokedCallback="false" />
```

### Component Counts (`VERIFIED`)
| Component Type | Count | Notable Highlights |
| :--- | :---: | :--- |
| **Activities** | 87 | `MainActivity`, `DeeplinkActivity`, `AlexaUIActivity`, `TtaActivity`, `RaActivity`, `VoiceActivity`, `LiveViewActivity` |
| **Activity Aliases** | 13 | `Launcher`, `MatterFastCommissionActivity`, `AlexaPlusIconAlias`, `ClassicIconAlias`, `LaunchAlexaActivity`, `UbiquityLinks` |
| **Services** | 142 | 20 foreground services (`AlexaService`, `AssistantService`, `RaOverlayService`, `ScreenCaptureService`, `AlertsCapabilityAgentService`, etc.), `PhoneNotificationListenerService`, `TelecomConnectionService`, `FirebaseMessageHandler` |
| **Broadcast Receivers** | 93 | Boot receivers, Bluetooth ACL receiver, Geofence receiver, Widget providers (`AskAlexaWidget`, `QuickActionsWidget`, `ShoppingListWidgetLarge`, `CalendarWidgetProvider`), `ProfileInstallReceiver` |
| **Content Providers** | 34 | `WakeWordModelContentProvider`, `SpeakerVerificationProfileProvider`, `VoiceChatContentProvider`, `FeatureFlagContentProvider`, `CrossAppContextProvider`, 8 `FileProvider` subclasses |
| **Permissions (`uses-permission`)** | 119 | Standard Android runtime/FGS + custom Amazon/FireOS/FVA IPC permissions |
| **Custom `<permission>`** | 35 | Signature-protected (`0x00000002` / `0x00000003`) IPC, extension, and wake-word permissions |
| **`<queries>` Declarations** | 75 | Headphone/audio companion apps (Sony, Bose, JBL, Sennheiser, Soundcore), messaging (WhatsApp, Messenger, Discord, Slack), music (Spotify), maps (Google Maps, Waze), ride/food/bank apps, `com.amazon.alexa.multimodal.gemini` |

---

## 3. Notable Application `<meta-data>` Keys (`OBSERVED`)

From [manifest_highlights.txt](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_highlights.txt):
- **Expo OTA Updates:** `expo.modules.updates.EXPO_UPDATE_URL`, `EXPO_UPDATES_CHECK_ON_LAUNCH = ON_ERROR_RECOVERY`.
- **Attribution / Deep Linking:** `io.branch.sdk.BranchKey` (`TestMode = false`).
- **Maps / Navigation:** `com.here.android.maps.*`, `com.here.sdk.access_key_id`.
- **Auth Identity:** `MAPIsolateApplication = true`, `MAPDeviceType = A2TF17PFR55MTB`.
- **ML Kit:** `com.google.mlkit.vision.DEPENDENCIES = barcode` (used for Matter/device QR scanning).
- **Crash & NDK Monitoring:** `com.bugsnag.android.DETECT_NDK_CRASHES = true`.
- **SoLoader & Play Splits:** `com.facebook.soloader.enabled = true`, `com.android.vending.splits.required = true`.

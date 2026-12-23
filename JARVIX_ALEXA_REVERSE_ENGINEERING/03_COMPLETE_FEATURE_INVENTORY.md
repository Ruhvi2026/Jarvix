# 03 — Complete Feature Inventory

Every feature below is established from verified manifest components, layouts, strings, DEX class names, or bundled native libraries/assets. Features not verified in the APK are not assumed.

---

## 1. Core AI & Assistant Capabilities

| Feature | Status | Evidence in APK |
| :--- | :---: | :--- |
| **Voice Assistant (Classic AVS)** | **VERIFIED** | `AlexaService`, `AssistantService`, `AlexaUIActivity`, `SpeechRecognizer` / `SpeechSynthesizer` capability agents, `res/raw/updated_ui_wakesound.ogg` |
| **Alexa+ / Conversational Mode (`ra`)** | **VERIFIED** | `com.amazon.alexa.ra.*` (5,219 DEX classes), `RaActivity`, `RaOverlayService` (FGS mic), `ConversationCapability`, `PersonalityCapability`, `RecommendationCapability`, `res/layout/remarkable_alexa_*`, `AlexaPlusIconAlias` |
| **Type-to-Alexa (Text Assistant)** | **VERIFIED** | `com.amazon.alexa.voice.tta.TtaActivity` (`SHOW_ALEXA_TYPE_UI`), layouts `text_ui_od_tta_*`, `TTA_error_*` strings |
| **Process-Text Context Menu Share** | **VERIFIED** | `AskAlexaShareSheetActivity` handling `android.intent.action.PROCESS_TEXT` (`text/plain`) |
| **Wake-Word ("Alexa") Hands-Free** | **VERIFIED** | `libpryon_lite-PRL2000.so`, `libpryon-lite-jni.so`, `V_1400KB.en-US.alexa.bin`, `X_OTG.en-US.alexa.bin`, `DavsWakeWordDownloadManager`, `HandsFreeIntroActivity`, `"Respond While Locked"` setting |
| **Voice ID / Speaker Verification (UVR)** | **VERIFIED** | `com.amazon.alexa.wakeword.speakerverification.*`, `com.amazon.alexa.handsfree.uservoicerecognition.*`, `EnrollmentActivity`, `KidsEnrollmentIntroductionActivity` |
| **Real-Time Visual Intelligence (RTVI) & Screen Share** | **VERIFIED** | `ScreenCaptureService` (`foregroundServiceType=0x20` mediaProjection), `VisualIDRTCSCService`, `com.amazon.rtvi.*` (`FaceDetectionData`, `CodeDetectionData`, `GestureData`), `TarazedMediaProjectionActivity` |

---

## 2. Smart Home, Devices & Accessories

| Feature | Status | Evidence in APK |
| :--- | :---: | :--- |
| **Smart Home Control & Device Discovery** | **VERIFIED** | Deep links `/devices.*`, `/home-manager.*`, `/energy`, `com.amazon.alexa.matter.*`, `com.amazon.whisperjoin.*` |
| **Matter Fast Commissioning** | **VERIFIED** | `MatterFastCommissionActivity` (`com.google.android.gms.home.matter.ACTION_COMMISSION_DEVICE`), `libCHIPController.so`, ML Kit `barcode` dependency |
| **Smart Home Camera Live View & Smart Alerts** | **VERIFIED** | `com.amazon.alexa.smarthomecameras.*` (506 classes), `LiveViewActivity`, `SmartAlertEventActivity`, `ALVUIService` (FGS mic+media), `LiveViewControllerCapabilityAgentService` |
| **Echo / Frustration-Free Setup (FFS) & Provisioning** | **VERIFIED** | `FFSBackgroundProvisioningServiceBinder`, `AuthenticatedEcdheTrustNegotiator`, `UnauthenticatedJPAKETrustNegotiator`, SoftAP IP whitelist (`10.201.126.241`, `192.168.11.1`) |
| **Alexa Accessories & Wearables (Frames, Earbuds)** | **VERIFIED** | `com.amazon.alexa.accessory.*` (5,284 classes), `AccessoryService`, `AutoImportForegroundService`, `KotaJobSchedulerService` (OTA), `GestureBroadcastReceiver`, `<queries>` for Sony/Bose/JBL/Sennheiser/Soundcore |
| **Ambient Mode (Tablet Clock & Photo Slideshow)** | **VERIFIED** | `ambient_settings_*` strings, `AlexaDeviceBackgroundImageActivity`, `com.amazon.photos.*` |

---

## 3. Productivity, Media & Communications

| Feature | Status | Evidence in APK |
| :--- | :---: | :--- |
| **Alarms, Timers & Reminders** | **VERIFIED** | `AlertsCapabilityAgentService` (`foregroundServiceType=0x400` systemExempted), `AlertsDisplayActivity`, deep links `/alarms.*`, `/timers.*`, `/reminders.*`, `ScheduleExactAlarm` |
| **Lists, Notes, Calendars & Home Widgets** | **VERIFIED** | `ShoppingListWidgetLarge`, `CalendarWidgetProvider`, `AskAlexaWidget`, `QuickActionsWidget`, deep links `/lists.*`, `/notes.*`, `/calendars.*` |
| **Routines & Featured Blueprints** | **VERIFIED** | Deep links `/routines`, `/routines/shared/.*`, `/routines/featured/.*`, `blueprints.amazon.*` URLs, `ShortcutsCapabilityAgentService` |
| **Music & External Media Player Control** | **VERIFIED** | `MediaPlaybackService` (FGS `0x02`), `ExternalMediaPlayerBroadcastReceiver`, `<queries>` for `com.spotify.music` & `MediaBrowserService`, Widevine DRM references |
| **Calling, Drop-In, Announcements & Messaging** | **VERIFIED** | `com.amazon.comms.calling.*` (1,787 classes), `com.amazon.deecomms.calling.*` (550 classes), `TelecomConnectionService`, `CallConnectionService`, WebRTC + PJSIP (`libpjsua2.so`), deep link `/announcements.*` |
| **Phone Notification Reading & Quick Reply** | **VERIFIED** | `PhoneNotificationListenerService` (`BIND_NOTIFICATION_LISTENER_SERVICE`), `AnnounceWithContentCapabilityAgentService`, `assets/parser_templates.json` (WhatsApp, Messenger, Slack, Google/Samsung Messages, Gmail, Ring) |
| **Navigation & Transit** | **VERIFIED** | `NavigationCapabilityAgentService`, `libheresdk.so`, `libmapbox-maps.so`, `<queries>` for Google Maps & Waze, deep link `/transit.*` |
| **Shopping, Commerce & Cooking/Recipes** | **VERIFIED** | `add_to_cart_color`, `fallbackAssetMapping.json` (`alexa-digital-commerce`), deep links `/shopping.*`, `/cooking-library.*`, `/recipe.*` |

---

## 4. Settings, Customization, Hidden & Developer Features

| Feature | Status | Evidence in APK |
| :--- | :---: | :--- |
| **Dynamic App Icon Switching** | **VERIFIED** | `activity-alias`: `AlexaPlusIconAlias`, `ClassicIconAlias`, `CloneClassicIconAlias` |
| **Language & Dynamic Language Switching** | **VERIFIED** | `LanguageSelectorActivity` (`DYNAMICLANGUAGESWITCHING`), `LocaleChangeService`, 140+ resource locales |
| **Privacy Dashboard & Mic Mute Chimes** | **VERIFIED** | `avs_med_state_privacy_mode_on.mp3` / `off.mp3`, deep link `/alexa-privacy-dashboard.*`, `PRIVACY_MODE` permission |
| **Debug / QA / Crash Test Hooks (Hidden/Internal)** | **OBSERVED** | `DebugMenuActivity`, `IntentionalCrashActivity` (`exported="true"`!), `ToggleQAModeReceiver` (guarded by `REAL_GET_TASKS`), `DevSettingsActivity`, `rn_dev_preferences.xml`, `com.amazon.apl.android.TestActivity` |
| **Biometric / Voice Purchasing Lock** | **VERIFIED** | `androidx.biometric.BiometricPrompt`, deep link `/voice-purchasing/oobe-view.*` |
| **Alexa Skills & Extensions Bridge** | **VERIFIED** | `UbiquityLinks` (`alexa-skills.amazon.*`), custom permissions `com.amazon.alexa.extensions.permission.SKILL` / `EXTENSION` |

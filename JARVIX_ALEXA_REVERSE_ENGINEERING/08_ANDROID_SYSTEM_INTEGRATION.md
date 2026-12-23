# 08 — Android System Integration Analysis

## 1. System Integration Matrix (`VERIFIED`)

| Android Subsystem | Present? | Manifest / DEX Evidence | Notes for JarviX |
| :--- | :---: | :--- | :--- |
| **Accessibility Service** | **NO** | Absent from `manifest_parsed.json` (`BIND_ACCESSIBILITY_SERVICE` not declared) | Alexa **cannot** observe or automate third-party app UIs; JarviX already has `JarvixAccessibilityService` as a major differentiator! |
| **Notification Listener** | **YES** | `PhoneNotificationListenerService` (`BIND_NOTIFICATION_LISTENER_SERVICE`, process `:alexa_accessory_nls`) + `parser_templates.json` | Reads/parses WhatsApp, Messenger, Slack, Gmail, Calendar notifications and announces/replies via accessory/voice |
| **Microphone / Voice Assist** | **YES** | `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE`, `ASSIST`, `VOICE_COMMAND`, `VOICE_SEARCH_HANDS_FREE` | Can act as default Android digital assistant (`LaunchAlexaActivity`) and run over lock screen |
| **Screen Capture (MediaProjection)** | **YES** | `ScreenCaptureService` (`fgs=0x20`), `TarazedMediaProjectionActivity`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Used by RTVI / Alexa+ screen-sharing & calling screen share |
| **Camera** | **YES** | `CAMERA`, `androidx.camera.*` (1,623 classes), `libVisionCamera.so`, ML Kit `barcode` | QR/barcode scanning (Matter/device setup), video calling, and RTVI visual context |
| **Location & Geofencing** | **YES** | `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `FOREGROUND_SERVICE_LOCATION`, `LocationSensorService`, `GeofenceTriggerReceiver` | Routine geofence triggers, local weather/search, navigation (`NavigationCapabilityAgentService`) |
| **Bluetooth & Companion Devices** | **YES** | `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`, `CompanionDeviceManager`, `AccessoryService` (`0x10`) | BLE device provisioning, audio routing, Echo Buds/Frames integration |
| **Wi-Fi & Local Network** | **YES** | `CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES`, `CHANGE_WIFI_MULTICAST_STATE`, `ACCESS_LOCAL_NETWORK` | SoftAP Echo provisioning, Matter/mDNS local device discovery |
| **Telecom & VoIP Calling** | **YES** | `TelecomConnectionService`, `CallConnectionService` (`BIND_TELECOM_CONNECTION_SERVICE`), `MANAGE_OWN_CALLS`, `CALL_PHONE`, `ANSWER_PHONE_CALLS` | Integrates Alexa VoIP/SIP calls cleanly into Android's native Telecom framework & Bluetooth car kits |
| **Media Controls** | **YES** | `MediaPlaybackService` (`0x02`), `MediaButtonService`, `<queries>` for `MediaBrowserService` & Spotify | Hardware headset media buttons and external music app control |
| **Exact Alarms & Boot** | **YES** | `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`, `AlertReschedulingBootCompletedReceiver`, `AlertsCapabilityAgentService` (`0x400`) | Survives reboot to reschedule alarms/timers/reminders |
| **Battery Optimization** | **YES** | `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `StandbyBucketMetricJobService` | Monitors App Standby Bucket & requests battery exemption for reliable hands-free wake word |
| **Package Visibility (`<queries>`)** | **YES** | 75 `<queries>` entries in `AndroidManifest.xml` | Explicit Android 11+ visibility for Spotify, WhatsApp, Maps, Waze, Zoom, Teams, Uber, Bose, Sony, etc. |
| **WorkManager & JobScheduler** | **YES** | `androidx.work.*` (416 classes), `SystemJobService`, `SystemForegroundService`, 25+ `JobIntentService`/`JobService` classes | Deferred uploads (contacts, voice profile MLIS, logs, metrics, OTA firmware) |
| **FireOS / OEM Bridges** | **OBSERVED** | `com.fireos.sdk.*` (`uses-feature required="false"`), `com.amazon.dee.app` IPC permissions | Optional enhancements on Fire tablets/phones; gracefully skipped on standard Android |

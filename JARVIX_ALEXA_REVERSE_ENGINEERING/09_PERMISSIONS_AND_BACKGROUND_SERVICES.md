# 09 — Permissions & Background Services

## 1. Permission Footprint (`VERIFIED`: 119 Declared, 35 Custom)

Alexa declares **119 `<uses-permission>`** entries ([manifest_parsed.json](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_parsed.json)):

| Category | Permissions Declared | Architectural Purpose |
| :--- | :--- | :--- |
| **Core Voice & Media** | `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `MODIFY_AUDIO_ROUTING`, `CAMERA`, `WAKE_LOCK` | Mic capture, audio focus/routing, camera setup/video, CPU wake during audio |
| **Foreground Services (8 Types)** | `FOREGROUND_SERVICE` + `_MICROPHONE`, `_MEDIA_PLAYBACK`, `_CONNECTED_DEVICE`, `_PHONE_CALL`, `_LOCATION`, `_DATA_SYNC`, `_MEDIA_PROJECTION`, `_SYSTEM_EXEMPTED` | Strict Android 14+ / 15+ / 17 FGS type compliance across every background domain |
| **Connectivity & Nearby** | `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NEARBY_WIFI_DEVICES`, `NEARBY_DEVICES`, `ACCESS_LOCAL_NETWORK`, `BLUETOOTH`, `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE` | Cloud streaming, SoftAP/BLE device onboarding, Matter/mDNS discovery |
| **Location** | `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `ACCESS_MEDIA_LOCATION`, `ACTIVITY_RECOGNITION` | Geofence-based Routines, transit/local intent |
| **Comms (SMS, Calls, Contacts)** | `READ_CONTACTS`, `WRITE_CONTACTS`, `CALL_PHONE`, `ANSWER_PHONE_CALLS`, `READ_PHONE_STATE`, `MANAGE_OWN_CALLS`, `SEND_SMS`, `RECEIVE_SMS`, `READ_SMS`, `RECEIVE_MMS` | Alexa hands-free calling, messaging, contact sync |
| **Notifications & Alarms** | `POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `USE_FULL_SCREEN_INTENT` | Live-activity style promoted notifications (Android 16+), exact alarms, incoming call UI |
| **Battery & Lifecycle** | `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `REQUEST_COMPANION_RUN_IN_BACKGROUND`, `REQUEST_COMPANION_USE_DATA_IN_BACKGROUND` | Persist wake-word/alarm/accessory daemons across reboots & Doze |
| **Auth & Security** | `USE_BIOMETRIC`, `USE_FINGERPRINT`, `CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS`, `GET_ACCOUNTS`, `USE_CREDENTIALS`, `MANAGE_ACCOUNTS`, `AUTHENTICATE_ACCOUNTS` | Passkey/Credential Manager, biometrics, Amazon MAP account sync |
| **Custom Amazon / IPC (30+)** | `com.amazon.identity.auth.device.perm.AUTH_SDK`, `com.amazon.alexa.fva.*`, `com.amazon.whisperjoin.*`, `com.amazon.alexa.extensions.permission.SKILL` | Cross-app SSO, FireOS/Qualcomm wake-word IPC, Matter/FFS provisioning |

---

## 2. Foreground Service Inventory (`VERIFIED`: 20 Services)

| Service Class | `foregroundServiceType` Bitmask | Decoded Type(s) | Process |
| :--- | :---: | :--- | :--- |
| `com.amazon.alexa.AlexaService` | `0x0000008a` | `microphone \| location \| mediaPlayback` | `:alexa` |
| `com.amazon.alexa.mobile.assistant.client.service.AssistantService` | `0x0000008a` | `microphone \| location \| mediaPlayback` | main |
| `com.amazon.alexa.mobile.assistant.client.service.MediaPlaybackService` | `0x00000002` | `mediaPlayback` | main |
| `com.amazon.alexa.ra.features.backgroundmode.RaOverlayService` | `0x00000080` | `microphone` | main |
| `com.amazon.alexa.visualid.service.VisualIDRTCSCService` | `0x00000080` | `microphone` | main |
| `com.amazon.alexa.smarthomecameras.service.ALVUIService` | `0x00000082` | `microphone \| mediaPlayback` | main |
| `com.amazon.alexa.ra.rtvi.ScreenCaptureService` | `0x00000020` | `mediaProjection` | main |
| `com.amazon.tarazed.sessionmanager.TarazedSessionAndroidService` | `0x00000020` | `mediaProjection` | main |
| `com.amazon.alexa.alertsca.AlertsCapabilityAgentService` (+`V2`) | `0x00000400` | `systemExempted` | main |
| `com.amazon.comms.calling.infrastructure.HeadsUpNotificationService` / `ActiveCallNotificationService` | `0x00000004` | `phoneCall` | main |
| `com.amazon.alexa.accessory.AccessoryService` | `0x00000010` | `connectedDevice` | accessory proc |
| `com.amazon.alexa.presence.service.PresenceForegroundService` | `0x00000010` | `connectedDevice` | `:AlexaPresenceForegroundService` |
| `com.amazon.alexa.aamb.proxy.AambProxyService` | `0x00000010` | `connectedDevice` | main |
| `com.amazon.alexa.hho.navigation.NavigationCapabilityAgentService` (+`V2`) | `0x00000008` | `location` | main |
| `com.amazon.alexa.sensor.location.LocationSensorService` | `0x00000008` | `location` | main |
| `com.amazon.alexa.accessory.frames.media.autoimport.AutoImportForegroundService` | `0x00000008` | `location` | main |
| `androidx.work.impl.foreground.SystemForegroundService` | `0x00000001` | `dataSync` | main |

---

## 3. Background Execution Strategy (`VERIFIED`)

- **WorkManager + JobScheduler:** Uses WorkManager (`SystemJobService`, `ConstraintProxy` receivers for battery, storage, connectivity) plus `JobIntentService` for uploads (MLIS voice enrollment, device logs, contacts sync, latency metrics).
- **Boot & Package Upgrade Resilience:** `InitializationBootCompleteReceiver`, `AlertReschedulingBootCompletedReceiver`, `PresenceForegroundServiceReceiver`, and `ApplicationUpgradeReceiver` (`MY_PACKAGE_REPLACED`) automatically restore alarms, geofences, and wake-word listeners after reboot or app updates.

# Phase 2 — Critical Service Crash, BAL, Backup & Comms Fixes

**AI মডেলে কাজ করার ধরন:** ২টি ছোট আলাদা চ্যাটে করুন (**Step 2A** এবং **Step 2B**) যাতে পুরনো মডেল ফোকাস না হারায়।  
**পূর্বশর্ত:** Phase 1 সম্পন্ন এবং সব ১৪৪টি টেস্ট পাস অবস্থায় থাকতে হবে।

---

## Step 2A: `WakeWordService` ফোরগ্রাউন্ড ক্র্যাশ ও Background Activity Launch (BAL) ফিক্স

### সমস্যা কোথায় (Verified Code Facts)
1. **`ForegroundServiceDidNotStartInTimeException` ক্র্যাশ ঝুঁকি:**
   - [WakeWordService.kt](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/service/WakeWordService.kt#L219-L222)-এ `WakeWordService.start(context)` সার্ভিস চালু করে `ContextCompat.startForegroundService(context, intent)` দিয়ে।
   - কিন্তু [WakeWordService.kt#L59-L108](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/service/WakeWordService.kt#L59-L108)-এ `startForeground(NOTIFICATION_ID, notification, ...)` কল হওয়ার **আগেই** `ACTION_STOP`, `ACTION_TOGGLE_PAUSE`, `ACTION_PAUSE_FOR_SESSION`, `ACTION_RESUME_AFTER_SESSION` এবং `if (!hasMic) { stopSelf(); return START_NOT_STICKY }` রিটার্ন করে। Android 8+ নিয়ম অনুযায়ী `startForegroundService()` দিয়ে সার্ভিস শুরু করলে ৫ সেকেন্ডের মধ্যে `startForeground()` না ডেকে `stopSelf()` করলে সিস্টেম অ্যাপ ক্র্যাশ করায়।
2. **Background Activity Launch (BAL) ব্লকিং:**
   - [WakeWordService.kt#L126-L139](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/service/WakeWordService.kt#L126-L139)-এ wake word শুনলে সরাসরি `startActivity(launchIntent)` কল করা আছে। Android 10–15+-এ ব্যাকগ্রাউন্ড/ফোরগ্রাউন্ড সার্ভিস থেকে সরাসরি `startActivity()` সিস্টেম ব্লক করে (যদি অ্যাপ ফোরগ্রাউন্ডে না থাকে বা `SYSTEM_ALERT_WINDOW` / `fullScreenIntent` না থাকে)।

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/java/com/example/jarvix/service/WakeWordService.kt`
- `app/src/main/java/com/example/jarvix/service/JarvixTileService.kt`
- `app/src/main/AndroidManifest.xml`

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 2A)

```text
You are editing ONLY WakeWordService.kt (and AndroidManifest.xml if adding USE_FULL_SCREEN_INTENT).
Read the attached files completely before making edits.

STRICT RULES:
- Preserve WakeWordService's existing package name, constants (CHANNEL_ID, NOTIFICATION_ID, ACTION_STOP, ACTION_TOGGLE_PAUSE, ACTION_PAUSE_FOR_SESSION, ACTION_RESUME_AFTER_SESSION), CallStateMonitor integration, and WakeWordEngine callbacks.
- Do NOT rewrite WakeWordEngine.kt or MainActivity.kt in this task.

TASK 1 — Fix ForegroundServiceDidNotStartInTimeException:
1. In `WakeWordService.start(context)`: check `Manifest.permission.RECORD_AUDIO` BEFORE calling `ContextCompat.startForegroundService(...)`. If permission is not granted, return without starting the service.
2. Add a private helper `ensureStartedForeground(contentText: String)` inside `WakeWordService` that immediately calls `startForeground(...)` (with `ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE` on API >= 29) and sets `isRunningInForeground = true`.
3. In `onStartCommand(...)`: if `!isRunningInForeground`, call `ensureStartedForeground("Starting JarviX Hands-Free...")` BEFORE any `stopSelf()` early return (for `ACTION_STOP`, `!hasMic`, or invalid action state). That guarantees Android's foreground contract is never violated even if started via `startForegroundService()`.

TASK 2 — Fix Background Activity Launch (BAL) on Android 10–15+:
In `onCommandCaptured` (`WakeWordService.kt`):
1. Build `launchIntent` targeting `MainActivity::class.java` with `FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP` and `JarvixTileService.EXTRA_INITIAL_COMMAND` / `JarvixTileService.EXTRA_START_VOICE` extras as before.
2. Keep a direct `startActivity(launchIntent)` attempt ONLY when `Settings.canDrawOverlays(this)` is true OR the app process importance is `ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND`.
3. Otherwise (and as fallback if `startActivity` throws or is blocked), post a high-importance alert notification on a separate notification channel (`"jarvix_wake_trigger"`, `IMPORTANCE_HIGH`) with a `PendingIntent` (`setContentIntent(launchPi)`) and `setAutoCancel(true)` (and `setFullScreenIntent(launchPi, true)` if `<uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />` is declared in `AndroidManifest.xml`), clearly showing `"JarviX heard you"` / the trailing command so tapping opens `MainActivity` directly.
4. Cancel the trigger notification cleanly when `ACTION_STOP` runs or after opening.

After editing, explain every line changed and do NOT invent methods outside the attached files.
```

---

## Step 2B: Backup Rules, `CommunicationToolsAdapter` SMS/SIM ফিক্স ও ইউনিট টেস্ট

### সমস্যা কোথায় (Verified Code Facts)
1. **Backup Exclusion Gap:**
   - [EncryptedSecretsStore.kt#L25](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/data/datastore/EncryptedSecretsStore.kt#L25) সিক্রেট রাখে `jarvix_secrets` (`datastore/jarvix_secrets.preferences_pb`) ফাইলে।
   - কিন্তু [data_extraction_rules.xml#L4-L8](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/res/xml/data_extraction_rules.xml#L4-L8) এবং [backup_rules.xml#L3-L7](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/res/xml/backup_rules.xml#L3-L7)-এ শুধু `datastore/system_memory.preferences_pb` বাদ দেওয়া হয়েছে, `datastore/jarvix_secrets.preferences_pb` বাদ দেওয়া হয়নি।
2. **`CommunicationToolsAdapter` SIM & SMS Edge Cases:**
   - [CommunicationToolsAdapter.kt#L284](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/tools/CommunicationToolsAdapter.kt#L260-L288): `findPhoneAccountHandleForSim` শেষে `accounts.getOrNull(matchedSub.simSlotIndex)` করে—ফোনে অতিরিক্ত VoIP/SIP calling account থাকলে ইন্ডেক্স ভুল হতে পারে। কেবল `matchedSub.subscriptionId` / `iccId` / `accounts.size <= 2` হলে বা ID ম্যাচ হলে তবেই পজিশনাল ফলব্যাক ব্যবহার করা নিরাপদ।
   - [CommunicationToolsAdapter.kt#L301-L315](file:///C:/Users/INDIA/Desktop/JarviX/app/src/main/java/com/example/jarvix/device/tools/CommunicationToolsAdapter.kt#L301-L325): `sendSms` `sentIntent` ছাড়াই সাথে সাথে `"SMS sent to ..."` রিটার্ন করে। আসলে এটি ক্যারিয়ার কিউতে পাঠায়—তাই একটি `sentIntent` (`PendingIntent`) বা অন্তত সৎ স্ট্যাটাস/লগার দিয়ে `"SMS queued/sent..."` হ্যান্ডেল করা উচিত।

### Android Studio-তে কোন ফাইলগুলো খুলবেন / Attach করবেন
- `app/src/main/res/xml/data_extraction_rules.xml`
- `app/src/main/res/xml/backup_rules.xml`
- `app/src/main/java/com/example/jarvix/data/datastore/EncryptedSecretsStore.kt` (শুধু রিড-অনলি রেফারেন্সের জন্য)
- `app/src/main/java/com/example/jarvix/device/tools/CommunicationToolsAdapter.kt`

### পুরনো AI মডেলের জন্য Copy-Paste Prompt (Step 2B)

```text
Perform these three small, exact fixes on the attached files WITHOUT changing public method signatures:

1. Backup exclusions (`data_extraction_rules.xml` and `backup_rules.xml`):
   Add `<exclude domain="file" path="datastore/jarvix_secrets.preferences_pb" />` to `<cloud-backup>`, `<device-transfer>`, and `<full-backup-content>`. Do not remove existing exclusions (`jarvix_memory_database*`, `jarvix_prefs.xml`, `datastore/system_memory.preferences_pb`).

2. SIM handle lookup safety (`CommunicationToolsAdapter.kt` inside `findPhoneAccountHandleForSim`):
   Before falling back to `accounts.getOrNull(matchedSub.simSlotIndex)`, filter `accounts` to telephony/SIM handles (e.g. checking `telecomMgr.getPhoneAccount(handle)` has `PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION` if available, or comparing `subscriptionId` / `iccId` / display label first) so a 3rd-party SIP/VoIP `PhoneAccount` cannot shift the SIM slot index.

3. SMS status honesty & sent broadcast intent (`CommunicationToolsAdapter.kt` inside `sendSms`):
   Create an explicit immutable `PendingIntent.getBroadcast(...)` for `"com.example.jarvix.SMS_SENT"` (or non-crashing safe `sentIntent`) passed to `sendTextMessage` / `sendMultipartTextMessage`, and change the immediate return text from `"SMS sent to ${match.displayName}."` to `"SMS queued for ${match.displayName}."` (keeping `ExecutionState.COMPLETED` so existing orchestrator logic works cleanly). Update no unrelated methods.

4. Create a tiny unit test `CommunicationToolsAdapterTest.kt` under `app/src/test/java/com/example/jarvix/device/tools/` testing phone regex normalization and contact lookup edge cases with blank queries or missing permissions if testable without Robolectric.
```

---

## Verification (Phase 2 শেষ করার পর)
টার্মিনালে চালান:
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest --console=plain
git diff --stat
```
সব টেস্ট পাস হলে কমিট করুন:
```powershell
git add -A
git commit -m "fix: harden WakeWordService FGS/BAL, backup exclusions, and SIM/SMS safety"
```
✅ **এরপর যান [`03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md`](./03_WHISPER_AND_BRIDGE_PROVIDER_WIRING.md)-এ।**

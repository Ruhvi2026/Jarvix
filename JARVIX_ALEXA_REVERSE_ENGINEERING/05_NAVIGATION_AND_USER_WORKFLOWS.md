# 05 — Navigation & User Workflows

## 1. Entry Points & Routing Graph (`VERIFIED`)

Alexa uses **intent-driven routing** through `DeeplinkActivity` (`launchMode=singleTask`) and exported `activity-alias` entrypoints, decoupling external OS triggers from internal React Native / Compose screens.

```mermaid
flowchart TD
    OS["Android OS / External Triggers"] --> Launcher["Launcher / AlexaPlusIconAlias"]
    OS --> VoiceIntent["ASSIST / VOICE_COMMAND / ALEXA_LISTEN"]
    OS --> ProcessText["PROCESS_TEXT (AskAlexaShareSheetActivity)"]
    OS --> QSTile["Quick Settings Tile (AskAlexaTileService)"]
    OS --> Widget["Widgets (AskAlexa / QuickActions / List / Calendar)"]
    OS --> Links["HTTPS App Links & alexa-branch://"]

    Launcher --> Main["MainActivity (RN + Home)"]
    Links --> Deep["DeeplinkActivity (URI Router)"]
    VoiceIntent --> LaunchAlexa["LaunchAlexaActivity"]
    QSTile --> LaunchAlexa
    Widget --> Deep
    LaunchAlexa --> AlexaUI["AlexaUIActivity / RaActivity (:alexa or main)"]
    ProcessText --> Tta["TtaActivity / AlexaUIActivity"]
    Deep --> Main
    Deep --> Ra["RaActivity (Alexa+ Conversations)"]
    Deep --> Settings["AlexaSettingsActivity"]
```

---

## 2. Deep Links & URI Schemes (`VERIFIED`)

From [manifest_highlights.txt](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_highlights.txt):

| Scheme / Host Pattern | Target Activity | Observed Routes |
| :--- | :--- | :--- |
| `https://alexa.app.link`, `alexa-branch://open` | `DeeplinkActivity` | Branch.io attribution & deferred deep linking |
| `https://alexa.amazon.com` (+ regional `.in`, `.co.uk`, `.de`, `.jp`, etc.) | `DeeplinkActivity` | `/chat.*`, `/alexa-conversations.*`, `/alexa-conversations/new.*`, `/alexa-conversations/view.*`, `/devices.*`, `/routines`, `/routines/shared/.*`, `/alarms.*`, `/timers.*`, `/reminders.*`, `/lists.*`, `/notes.*`, `/music.*`, `/calling.*`, `/emergency-assist.*`, `/settings.*`, `/alexa-privacy-dashboard.*`, `/voice-enrollment/egress.*` |
| `https://alexa-skills.amazon.*` | `UbiquityLinks` (alias) | `/apis/custom/skills/.*`, `/apis/kitchen/.*` |
| `alexa://handsfree/settings` | `AlexaSettingsLauncherActivity` | Opens Hands-Free voice settings directly |
| `alexa://social/share/external` | `ShareSheetActivity` | External social sharing |
| `com.amazon.intent.action.VKICK` / `SHOW_ALEXA_VOICE_UI` / `SHOW_RA_UI` / `SHOW_ALEXA_TYPE_UI` | `AlexaUIActivity` / `RaActivity` / `TtaActivity` | Internal voice, Alexa+ overlay, and text-UI triggers |

---

## 3. System-Level User Workflows (`OBSERVED` / `INFERRED`)

### 3.1 Assistant Invocation Paths (`VERIFIED`)
1. **System Default Assistant (`android.intent.action.ASSIST`):** Handled by `LaunchAlexaActivity` alias; launches voice sheet or Alexa+ sheet over lock screen (`ShowOverLockScreenActivity`, `UnlockDeviceActivity`) if enabled.
2. **Bluetooth / Voice Button (`VOICE_COMMAND` / `VOICE_SEARCH_HANDS_FREE`):** Routed to `VoiceCommandActivity` / `VoiceHandsFreeSearchActivity`.
3. **Always-On Quick Settings Tile:** `AskAlexaTileService` toggles or launches assistant from Android notification shade (`QSEducationActivity` explains this flow).
4. **Home Screen Widgets (4 Widgets Declared):**
   - `AskAlexaWidget` (`ask_alexa_widget_info.xml`)
   - `QuickActionsWidget` (`quick_actions_widget_info.xml` with `quick_actions_item_ask_alexa_plus`)
   - `ShoppingListWidgetLarge` (direct `+` add-item action without opening full app)
   - `CalendarWidgetProvider` (direct calendar add/navigation actions)
5. **Selected Text Lookup (`ACTION_PROCESS_TEXT`):** Selecting text in any Android app offers "Ask Alexa" via `AskAlexaShareSheetActivity`.

### 3.2 First-Time Hands-Free & Permission Onboarding (`VERIFIED`)
Observed in `strings_interesting` and `HandsFreeIntroActivity` / `SinglePermissionsActivity`:
- Step 1: Value proposition screen (`HandsFreeIntroActivity`) with "Get Started" / "Later" (skipping triggers confirmation modal).
- Step 2: Pre-permission primer (`"Choose 'While using the app'"` for Android 11+ `RECORD_AUDIO`).
- Step 3: Optional `"Respond While Locked"` dialog (`alexa_handsfree_show_on_lock_screen_alert_text` explicitly warns users it is not cryptographically secure against voice recordings).
- Step 4: Deep-link fallback to Android App Info (`alexa_handsfree_permission_manual_dialog_go_to_permissions`) if user denies permanently.

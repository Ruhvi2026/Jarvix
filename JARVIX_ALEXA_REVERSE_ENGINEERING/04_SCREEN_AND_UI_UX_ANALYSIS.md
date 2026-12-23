# 04 — Screen & UI/UX Analysis

> **Static Analysis Limitation (`UNKNOWN` Runtime Visuals):** No live Android device or emulator was attached (`adb devices` returned zero devices). Therefore, live rendered UI screenshots **could not be captured**, and no `screenshots/` runtime captures exist. Extracted icon/asset references are stored in [`extracted_assets/`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/extracted_assets/).

---

## 1. Hybrid UI Architecture (`VERIFIED`)

Alexa does **not** use a single UI framework; it combines four rendering layers across 87 activities and 730 XML layouts:

1. **React Native + Expo + Hermes (Primary App Shell & Modern Tabs):** `assets/index.bundle.hbc` (118.31 MB, HBC v96) + `assets/smartfragments.bundle.hbc` (3.61 MB) backed by Fabric & TurboModules (`libalexamobilereactnative.so`, `libreanimated.so`, `libreact_codegen_rnscreens.so`).
2. **Jetpack Compose + Material 3 / Material 3 Expressive:** 20,366 `androidx.compose.*` DEX classes, plus `m3expressive_button_shape_state_list.xml` and `m3_split_button_*`. Used heavily in newer Alexa+ (`ra`) and bottom-sheet assistant surfaces.
3. **Native Android XML Views (`res/layout/`):** 730 layouts (338 Alexa-specific), handling Voice Bottom Sheet, Type-to-Alexa, Calling, Hands-Free OOBE, Permissions, Settings, and Notifications.
4. **APL (Alexa Presentation Language) + WebView:** `libapl-jni.so` renders server-driven interactive voice cards; `res/raw/cvf_dark_theme.js` injects CSS dark themes into web portals.

---

## 2. Key Screens & Layout Inventory (`OBSERVED`)

| Screen / Activity | Layout / Framework Indicators | Purpose & UI Components |
| :--- | :--- | :--- |
| **`MainActivity`** | RN + `amahc_home_container`, `bottom_navigation_bar`, `amahc_card_studio` | Primary hub (Home favorites, Devices, Routines/More) with skeleton placeholders (`amahc_card_studio_skeleton_*`) |
| **`AlexaUIActivity`** | `bottom_sheet_assistant`, `bottom_sheet_assistant_header`, `bottom_sheet_user_input`, `bottom_sheet_apl_view`, `bottomsheet_overflow_menu` | Voice assistant bottom-sheet overlay: listening/thinking/speaking states, APL cards, suggestion pills (`bottomsheet_ui_pill_result_view_item`), hint chat items |
| **`TtaActivity`** | `text_ui_od_tta_alexa_response_item`, `text_ui_od_tta_in_chat_hint`, `text_ui_tta_card_view_item` | Type-to-Alexa text conversation UI with chat bubbles, inline hint chips, and error banners |
| **`RaActivity` / `RaOverlayService`** | `ra_main_layout`, `ra_floating_overlay`, `remarkable_alexa_sheet_assistant`, `agent_forward_floating_alexa_input_bar` | Alexa+ multimodal assistant sheet & floating overlay bar (`agent_ingress_live_mode_container`, like/dislike/refresh/share Lottie feedback) |
| **`EnrollmentActivity`** | `settings_preference_voice_profile`, `EnrollmentTermsActivity`, `LockScreenSettingActivity` | Voice ID training wizard with consent primer, phrase training, and lock-screen toggle |
| **`HandsFreeIntroActivity`** | `alexa_handsfree_intro_layout`, `alexa_handsfree_permission_layout`, `mosaic_alexa_*` | Hands-Free onboarding, Android 11+ `"While using the app"` mic primer dialogs, rejection confirmation dialog |
| **`CallActivity` / `NativeCallActivity`** | `active_call_view`, `active_video_call_view`, `fiesta_*`, `mosaic_*`, `call_bottom_sheet_dialog` | Audio/video calling, speaker/mic/camera toggles, live captioning toggle (`fiesta_call_captioning_toggle_*`), call rating sheet |
| **`LiveViewActivity`** | `com.amazon.alexa.smarthomecameras.*` | Smart home camera WebRTC stream + talk-back (`ALVUIService`) |
| **`AlexaSettingsActivity`** | `settings_preference_activity`, `remarkable_alexa_settings`, `alexa_settings_preferences_uvr_available.xml` | Native preference screens for Hands-Free, UVR, Language, Ambient, and Open-Source Licenses |

---

## 3. Design Tokens: Colors & Typography (`VERIFIED`)

From [resources_summary.json](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/resources_summary.json) and [cvf_dark_theme.js](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/extracted_assets/res/raw/cvf_dark_theme.js):

| Token Name | Hex Value | Usage |
| :--- | :--- | :--- |
| `accent` / `active` / `alexa_setup_active` | `#00CAFF` | Classic Alexa cyan active listening ring / highlight |
| `alexaBlue` / `action10` | `#0070BA` / `#0078BE` | Primary interactive CTA blue |
| `aplus_upsell_text` / `agent_ingress_live_mode_container` | `#126DFF` | **Alexa+ deeper cobalt/indigo accent** & live-mode pill |
| `alexa_glow` | `#40126DFF` | Translucent Alexa+ glow halo |
| `backgroundColor_dark` | `#010B14` (`#010B13` in WebView JS) | Deep navy-black dark theme surface |
| `ambient_background` | `#131417` | Ambient / Dark card surface |
| `alexa_setup_background` | `#163954` | Onboarding / Setup navy gradient surface |
| `amazon_smile` | `#FF9900` | Amazon brand orange accent |
| `Icon10` / `Icon10_dark` | `#FA473C` / `#FF5252` | Error / alert red |

- **Typography (`VERIFIED`, 68 font assets):** Proprietary `alexa_sans_display_*` & `alexa_sans_text_*` (regular/medium/bold/light + oblique), `amazon_ember_display_*`, `amazon_ember_mono_*`, `bookerly_*`, `mosaic_icons(_v2)`, and `roboto_medium_numbers`.

---

## 4. Animations & State Presentation (`VERIFIED`)

- **154 JSON Lottie Animations & 128 XML `anim` + 56 `animator` resources:** Includes `lottie_alexa_logo_a_intro/idle/outro_assets.json`, `lottie_activity_indicator_entry/loop.json`, `lottie_aic_like/dislike/refresh/share_expanded.json`, `confirmation_lottie.json`, `alexa_personality_styles_lottie.json`.
- **UI States Identified:**
  - **Voice States:** `amazon_avs_notification_alexa_state_idle` ("Tap the button for Alexa"), `listening` ("Listening…"), `thinking` ("Thinking…"), `speaking` ("Speaking…"), plus `bottom_sheet_ui_conversation_thinking_item`.
  - **Loading:** Skeleton blocks (`amahc_card_studio_skeleton_block`, `loading_progress_dialog`).
  - **Empty:** `bottomsheet_empty_view`, `voice_ui_od_empty`, `ambient_error_no_photos_title`.
  - **Error:** `amahc_error_page_title` ("No network found" / "Tap here to retry"), `TTA_error_lost_connection`, `TTA_error_server_issue`, plus audio cue `alexa_app_system_state_error_generic_1.mp3`.

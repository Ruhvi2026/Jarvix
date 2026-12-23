# 14 — AI Assistant Behaviour & Multimodal Workflows

> **Scope Note:** Server-side LLM model weights, system prompts, and cloud orchestration remain **`UNKNOWN`**. All behavioural observations below come strictly from client-side APK artifacts (`ra`, `rtvi`, `solver.js`, `exit_intent_model_int8.onnx`, and UI layouts).

---

## 1. Dual Assistant Paradigms: Classic AVS vs. Alexa+ (`ra`) (`VERIFIED`)

Alexa `2.2.739222.0` ships two coexisting interaction architectures:
1. **Classic Turn-Based AVS (`AlexaUIActivity` + `TtaActivity`):**
   - Trigger → `LISTENING` → `THINKING` → `SPEAKING` + single Card/APL response (`bottom_sheet_ui_conversation_request_item` / `response_item` / `thinking_item`).
2. **Next-Gen Conversational AI — Alexa+ / Remarkable Alexa (`com.amazon.alexa.ra.*`, 5,219 DEX classes):**
   - Introduces persistent conversation threads (`/alexa-conversations/new`, `/alexa-conversations/view`, `ConversationCapability`, `RecommendationCapability`, `PersonalityCapability`), floating overlay (`RaOverlayService`, `ra_floating_overlay`), live-mode pill (`agent_ingress_live_mode_container`), and explicit feedback actions (`lottie_aic_like/dislike/refresh/share_expanded.json`).

---

## 2. Multimodal Context: RTVI & Screen Capture (`VERIFIED`)

`com.amazon.rtvi.*` and `com.amazon.alexa.ra.rtvi.ScreenCaptureService` reveal a **Real-Time Visual Intelligence (RTVI)** pipeline:
- Supports CameraX frames, MediaProjection screen capture (`ScreenCaptureService`, `foregroundServiceType=0x20`), and local visual metadata (`FaceDetectionEnrichmentData`, `CodeDetectionEnrichmentData`, `GestureEnrichmentData`, `CachedFrameMetadata`) alongside voice streams (`VisualIDRTCSCService`).
- Uses `TarazedSessionAndroidService` (WebRTC data/media session controller) to stream low-latency multimodal frames when user invokes visual/live mode.

---

## 3. Adaptive Response Rendering (`assets/solver.js` & APL) (`VERIFIED`)

Instead of hardcoding card grids per screen size, Alexa bundles [`assets/solver.js`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/extracted_assets/assets/solver.js) (`LayoutSolver`, 827 lines):
- **Input:** Candidate UI fragments `{ id, type, relevancy }` + grid rules (`minSize`, `maxSize`, `anchor`, `minAspectRatio`, `maxAspectRatio`, `maxGridDensity`).
- **10-Step Deterministic Pipeline:** Filter/cap by priority → anchor placement → Cartesian scoring (`position - adjacencyWeight - gapPenaltyWeight`) → shift → grow respecting aspect ratio → re-center → fill gaps → collision repair → clamp bounds.
- Paired with `assets/temp.json` dynamic card templates (`EventBusAction`, `DismissCardAction`) and `libapl-jni.so` for interactive rich cards.

---

## 4. Conversation Lifecycle, Alexa+ (`ra`) UX & Error Recovery (`VERIFIED` / `OBSERVED`)

Decoded `res/values/strings.xml` via Apktool 3.0.3 (`ev_84f1405a...`) reveals detailed Alexa+ (`ra_*`) conversational UX patterns directly adoptable by JarviX:
- **Rotating "Deep Thinking" Micro-Copy (`ra_deep_thinking_fallback_0..14`):** 15 rotating progress labels (`"Just a sec..."`, `"Working on it..."`, `"Confirming the details..."`, `"I'm searching now..."`, `"Gathering the info..."`) prevent static spinner fatigue during slow LLM/search turns.
- **Live Voice Session Controls & Background Opt-In:** Persistent call-style notification controls (`End`, `Mute`, `Unmute`), floating window launcher (`ra_launch_intent_icon_desc`), `"Share camera"` (`ra_overlay_camera_button`), and explicit conflict handling (`"Playing music and audiobooks isn't available in a live session"`, `"Camera In Use"`).
- **Conversation History & Attachments:** Threads grouped by `Today` / `Yesterday` / `Chats from the past 24 hours`, profile switcher (`All profiles toggle`), file attachment badge, and deletion confirmation clarifying what voice transcripts vs. reminders are deleted.
- **Long Prompt & Safety Handling:**
  - `ra_long_text_converted_to_file`: `"Your text was too long, so we converted it to a file"`.
  - `ra_malicious_url_alert_description`: Built-in untrusted/suspicious link blocker dialog.
  - `ra_citation_sources_title` (`"Sources"`) and `ra_chat_regenerate_trigger_text` (`"Can you rephrase that"`).
- **Local Follow-Up Exit Detection (`VERIFIED`):** When in continuous listening/live conversation, `exit_intent_model_int8.onnx` scores short utterances locally (`"stop"`, `"shut up"`, `"mute mic"`, `"end conversation"`, `"privacy mode"`) to terminate the session immediately without cloud round-trip lag.
- **Ambiguity & Unsupported Requests (`OBSERVED`):**
  - `LauncherDirectivePayload$DisambiguateAndLaunchTarget` shows structured disambiguation when multiple app/device targets match a command.
  - `res/raw/frictive_prompts_response.json` handles graceful fallbacks (`NoAnswerFound`).
  - Explicit offline/HTTP recovery banners (`"No network found — Tap here to retry"`, `TTA_error_*` strings, `ra_dictation_voice_not_detected_toast_title`).

# JARVIX — Implementation Master Roadmap (Locked Decisions)

**Updated:** 29 December 2026  
**Baseline Commit:** `c832b48389647d7e3dbafb3c7a00f58f637fca37`  
**Status:** Active execution roadmap incorporating codebase audit findings and locked product/architecture decisions.

---

## 1. Locked Architecture & Product Decisions

0. **Brand Naming Rule (Permanent):** Always use **`Jarvis`** (not `JarviX`/`Jarvix`) in all UI text, prompts, notifications, backend routes/copy, and documentation. *(Internal Kotlin package `com.example.jarvix` / DB filenames remain unchanged until final release `applicationId` rename so nothing breaks.)*
1. **Repository layout:** Monorepo — Android app (`:app`) + `jarvix-backend/` (Cloudflare Worker TypeScript + Supabase SQL migrations).
2. **Backend & Auth:**
   - **Cloudflare Worker** API gateway (no R2, no D1 in no-card MVP) + **Supabase Auth & Postgres** (`ap-south-1` Mumbai).
   - **Authentication from MVP:** Email + Password (verify/reset) **and** Google Sign-In (`Android Credential Manager`).
   - **Server-authoritative entitlements:** `user_entitlements` enforces capabilities (`chat` vs `agent_step`/`vision`); Play Integrity / signing digest added before broad public release.
   - **AI & STT MVP:** Android-native STT for MVP; Worker starts with mock/test provider, then 1 approved owner AI provider after terms, India latency, and cost review.
   - **API base URLs:** `BuildConfig.JARVIX_API_BASE_URL` (`http://10.0.2.2:8787` in debug, configurable HTTPS placeholder in release).
3. **Edition Split (`standard` vs `power`):**
   - **Standard (Play-Safe):** Chat, Voice (Android-native STT, TTS, Wake Word), Alarm/Timer/Flashlight/Volume/SettingsPanel, `WebSearchTool`, `PlayMedia`, `OpenMapsNavigation`, Voice Call (`ACTION_DIAL`/VoIP) + Call Guard (`READ_CONTACTS`, `READ_PHONE_STATE`), and a lightweight **Local/Weather search context** using `ACCESS_COARSE_LOCATION`.
   - **Power-Only (`src/power`):** `JarvixAccessibilityService`, `AccessibilityDeviceAdapter`, `ShizukuDeviceAdapter`, `MobileRunBridgeAdapter`, `ReadActiveScreen`, `TakeScreenshot`, `PowerOverlayController`/`Service`, `accessibility_service_config.xml`, Shizuku Gradle dependencies (`powerImplementation`), `CALL_PHONE`, `SEND_SMS`, `SYSTEM_ALERT_WINDOW`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and `ACCESS_FINE_LOCATION`.
4. **Local LLM & ML Dependencies:**
   - Remove `LocalOnDeviceLlmProvider`, `Force Offline`, `mediapipe-tasks-genai`, and `tensorflow-lite` from **release** builds (keep debug-only under `BuildConfig.DEBUG` / `debugImplementation`).
   - Keep `onnxruntime-android` for Silero VAD / KWS wake-word detection.
5. **Safety Policy:**
   - Single `ActionSafetyGate` / `GuardedActionDispatcher` covering all routes (`executeRemainingSteps`, `PhoneUseAgentLoop`, `ComparisonSubAgentRunner`, `handleConversation`, `ReadActiveScreen`, `SearchInApp` fallback, `ExecutionRouter`/adapters).
   - Unlabelled `TapNormalized` (`tap_xy`) fails closed in financial/uncertain contexts.
   - Remove `AutonomyMode` switch (`CONTROLLED` vs `ADVANCED_AUTONOMOUS`).
   - **Direct Call allowed ONLY for saved preferred contacts**; all other calls, SMS, WhatsApp, send, publish, delete, submit require explicit confirmation.
   - Payment, transfer, purchase finalisation, banking/UPI/wallet/password-manager access remain permanently blocked.
6. **Wake-Word & Media-Pause Fix (Redmi Note 13 5G, Android 15):**
   - **Immediate:** Add `AudioManager.isMusicActive` guard + bundle official `assets/models/silero_vad.onnx` with dynamic v4/v5 tensor shape/output handling in `VadDetector.kt`.
   - **Siri-like Permanent:** Integrate `openWakeWord` (`"Hey Jarvis"`) via `KeywordSpotterEngine` (`OpenWakeWordSpotter` on existing `onnxruntime-android`) so `SpeechRecognizer` never opens until `"Hey Jarvis"` matches.
   - **Optional Voice Match:** 3-sample local voiceprint enrollment in Onboarding (with **Skip** button) and `VoiceMatchProfileStore` cosine-similarity verification (strictly on-device; never uploaded).
   - Note: Green mic dot during passive `AudioRecord` is expected on Android 15 and acceptable.

---

## 2. Phase Sequence & Approval Gates

> **Workflow rule:** Complete each phase, report results + what is needed for the next phase, and wait for explicit **Proceed** before starting the next phase.

| Phase | Scope | Key Deliverables | Status |
|---:|---|---|---|
| **0** | Baseline & Doc Hygiene | Baseline build/test/APK/manifest report, delete obsolete docs/APKs, canonical docs | **Complete** |
| **1** | Central Safety Gate + Audio/VAD/KWS | `ComparisonSynthesizerTest` fix, `ActionSafetyGate`/`GuardedActionDispatcher`, `tap_xy` fail-closed, `OpenWebUrl` block, `ask_confirmation` fix, cancelable HTTP, `AutonomyMode` removal, `isMusicActive` guard + `silero_vad.onnx` dynamic v4/v5 + `OpenWakeWordSpotter` (`"Hey Jarvis"`) + optional `VoiceMatchProfileStore` | **Complete** (awaiting final device QA) |
| **2** | Worker Backend (`jarvis-backend/`) | Wrangler dev/prod config, JWT/JWKS verify, `/v1/health`, `/v1/me`, `/v1/usage`, `/v1/ai/generate`, `/v1/ai/stream`, `/v1/devices/register`, mock + NVIDIA adapters, fast `node --test` (4/4 pass) | **Complete** |
| **3** | Supabase Schema & Quota Ledger | `0001_jarvis_core_schema.sql` & `0002_rls_and_atomic_quota.sql` (RLS + atomic `reserve_usage` / `settle_usage` + kill switch) | **Complete** (apply SQL in Supabase Dashboard) |
| **4** | AI Gateway & Provider Migration | `nvidia-adapter.ts`, `JarvisCloudLlmProvider`, `DefaultAIProviderManager` no-silent-local-fallback, `JarvisContainer` wired | **Complete** |
| **5** | Android Auth & Usage UX | `AuthScreen` (Email+Password + Google Credential Manager + Consent gate), `AuthSessionStore` (Keystore AES-256-GCM), `JarvisApiClient`, `BuildConfig` public config, `AuthRoute` in `MainActivity` | **Complete** |
| **6** | Standard / Power Split | `EditionCapabilities`, `shizuku` moved to `powerImplementation`, `mediapipe`/`tflite` moved to `debugImplementation`, `LocalWeatherHelper` (`ACCESS_COARSE_LOCATION`), `ACCESS_FINE_LOCATION` Power-only, `ExampleInstrumentedTest` flavor-aware | **Complete** (run final release APK verification later) |
| **7** | Privacy, Operations & Admin | `PRIVACY_AND_OPERATIONS.md`, kill switch, secret rotation & DPDP readiness checklist | **Complete** |
| **8** | Subscriptions (post-metering) | Only after beta usage & unit cost measurements | Deferred |
| **9** | CI, Device QA & Controlled Beta | `.github/workflows/ci.yml` created; production `applicationId`, release signing, ONNX wake-word live test & Play Console pending launch | Ready for QA |

---

## 3. Information Needed Per Upcoming Phase
- **Before Phase 1:** Confirm Proceed (plus whether you prefer `Sherpa-ONNX` or `openWakeWord` for the KWS implementation; optional USB/ADB check on Redmi Note 13 5G after edits).
- **Before Phase 2–3:** Cloudflare login (`wrangler login`), Supabase `jarvix-dev` (`ap-south-1`) URL & publishable key (service role set directly as Worker secret), Google Cloud Web OAuth Client ID.
- **Before Phase 4:** Chosen AI provider decision + budget caps (API key set directly as Worker secret).
- **Before Phase 6/9 Release:** Production `applicationId` (replacing `com.example.jarvix`), support/privacy email, release keystore (`.jks`), Play Console / Android Developer Verification accounts.

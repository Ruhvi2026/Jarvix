# Jarvis — Privacy, Data Lifecycle & Operations Guide

## 1. Data Inventory & Minimisation
| Data Item | Location | Leaves Device? | Retention / Deletion |
|---|---|---|---|
| Auth session tokens | Android Keystore AES-256-GCM (`jarvis_auth_session`) | HTTPS to Worker/Supabase | Cleared immediately on sign out |
| Voice Match embedding | Local DataStore (`jarvis_voice_match`) | **Never** | Deleted on Skip / Clear Voice Match |
| Raw microphone audio | RAM during active STT only | Only when user requests STT | Not retained by default |
| Screen UI tree / screenshot (Power) | RAM only | Only on active user task (banking/OTP/CAPTCHA blocked locally) | Never persisted to disk |
| Room memory & saved addresses | Local SQLite (`jarvis_memory_database`) | **Never** (excluded from backup) | Cleared via Settings → Clear Memory |
| Account profile, devices, usage ledger | Supabase PostgreSQL (`eu-west-1` dev) | HTTPS via Worker | Deleted on account deletion request |
| Logs | Worker structured JSON | Server logs | Request IDs & status codes only (no prompts/tokens/keys) |

## 2. Emergency AI Kill Switch
1. **Supabase:** `update public.feature_flags set enabled = false where flag_key = 'global_ai_enabled';`
2. **Cloudflare Worker:** set `GLOBAL_AI_ENABLED = "false"` in Worker env vars.
   - Immediately returns HTTP `503 AI_DISABLED` before any provider call.

## 3. Secret Rotation Procedure
1. Rotate `NVIDIA_API_KEY`, `SUPABASE_SECRET_KEY`, or `CLOUDFLARE_API_TOKEN` in the provider dashboard.
2. Update Worker binding via `npx wrangler secret put <NAME> --env production`.
3. Update local gitignored `.env` (never commit `.env` or `.dev.vars`).

## 4. Account Export & Deletion (DPDP Readiness)
- Export: Query `profiles`, `devices`, `user_entitlements`, `quota_windows`, `usage_ledger` scoped by `auth.uid()`.
- Delete: Delete the user from `auth.users` (cascades to all public tables), and instruct client to call `wipeAllDataAndCredentials()` + `authSessionStore.clearSession()`.

## 5. Pre-Launch Checklist (When Ready for Store / Public Release)
- [ ] Replace `com.example.jarvix` with final Play-safe `applicationId`.
- [ ] Generate & securely back up release `.jks` keystore; register release `SHA-1`/`SHA-256` in Google Cloud OAuth & Play App Signing.
- [ ] Switch GCP OAuth Consent Screen from **Testing** to **Production**.
- [ ] Enable Google provider in Supabase Auth using `GOOGLE_WEB_CLIENT_ID` & `GOOGLE_WEB_CLIENT_SECRET`.
- [ ] Provision `jarvis-prod` Supabase project in `ap-south-1` (Mumbai) for lowest India latency.
- [ ] Bundle verified ONNX wake-word models (`silero_vad.onnx`, `melspectrogram.onnx`, `embedding_model.onnx`, `hey_jarvis_v0.1.onnx`) in `app/src/main/assets/models/`.
- [ ] Run `apkanalyzer` on release Standard APK to confirm zero Shizuku/Accessibility/MediaPipe/TFLite classes.

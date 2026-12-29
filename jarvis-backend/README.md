# Jarvis Backend (`jarvis-backend`)

Cloudflare Worker API Gateway + Supabase PostgreSQL migrations for **Jarvis**.

## Structure
- `src/index.ts` — API routes (`/v1/health`, `/v1/me`, `/v1/usage`, `/v1/ai/generate`, `/v1/ai/stream`, `/v1/devices/register`).
- `src/auth/verify-supabase-jwt.ts` — WebCrypto JWKS verification (`RS256` / `ES256`, issuer & expiry checks).
- `src/ai/adapters/` — `mock-adapter.ts` (development/testing) and `nvidia-adapter.ts` (NVIDIA NIM OpenAI-compatible streaming/non-streaming).
- `src/quota/quota-store.ts` — Calls atomic Postgres `reserve_usage` / `settle_usage` RPCs (with local in-memory limiter for tests).
- `migrations/` — Supabase SQL schema, RLS policies, and atomic quota functions.

## Fast Unit Tests (no Wrangler login required)
```bash
npm test
```

## Supabase Setup
1. Open Supabase SQL Editor and run in order:
   - `migrations/0001_jarvis_core_schema.sql`
   - `migrations/0002_rls_and_atomic_quota.sql`
2. Under **Authentication → Providers → Google**, enable Google and paste your `GOOGLE_WEB_CLIENT_ID` and `GOOGLE_WEB_CLIENT_SECRET` from local `.env`.
3. Under **Authentication → URL Configuration**, add redirect URI: `jarvis://auth/callback`.

## Cloudflare Worker Secrets (NEVER commit secrets)
```bash
npx wrangler secret put SUPABASE_URL --env production
npx wrangler secret put SUPABASE_JWKS_URL --env production
npx wrangler secret put SUPABASE_SECRET_KEY --env production
npx wrangler secret put NVIDIA_API_KEY --env production
```

## Emergency AI Kill Switch
Set `global_ai_enabled = false` in Supabase `public.feature_flags` (or set `GLOBAL_AI_ENABLED = "false"` in Worker env vars) to immediately pause all AI traffic with HTTP `503 AI_DISABLED`.

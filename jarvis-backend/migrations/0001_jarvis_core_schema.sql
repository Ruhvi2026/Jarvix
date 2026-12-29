-- Jarvis Core Schema (Supabase PostgreSQL)
-- Run in Supabase SQL Editor or via Supabase CLI migrations.

create extension if not exists pgcrypto;

-- 1. User profiles
create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text,
  display_name text,
  status text not null default 'active' check (status in ('active', 'suspended', 'deleted')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- 2. Registered devices (random installation IDs; no IMEI/phone number)
create table if not exists public.devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  device_id text not null,
  edition text not null check (edition in ('standard', 'power')),
  app_version text not null,
  android_version text not null,
  revoked_at timestamptz,
  last_seen_at timestamptz not null default now(),
  created_at timestamptz not null default now(),
  unique (user_id, device_id)
);

-- 3. Server-defined plan catalog
create table if not exists public.plan_catalog (
  plan_code text primary key,
  display_name text not null,
  daily_request_limit integer not null,
  monthly_request_limit integer not null,
  max_output_tokens integer not null,
  allows_power_agent boolean not null default false,
  is_active boolean not null default true,
  created_at timestamptz not null default now()
);

-- 4. User entitlements (server authoritative)
create table if not exists public.user_entitlements (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  plan_code text not null references public.plan_catalog(plan_code) default 'free',
  edition_capability text not null default 'standard' check (edition_capability in ('standard', 'power')),
  status text not null default 'active' check (status in ('active', 'expired', 'revoked')),
  valid_until timestamptz,
  updated_at timestamptz not null default now()
);

-- 5. Daily/monthly quota counters (UTC windows)
create table if not exists public.quota_windows (
  user_id uuid not null references public.profiles(id) on delete cascade,
  window_date date not null,
  requests_used integer not null default 0,
  tokens_used bigint not null default 0,
  primary key (user_id, window_date)
);

create table if not exists public.global_quota_windows (
  window_date date primary key,
  requests_used integer not null default 0,
  daily_request_ceiling integer not null default 5000
);

-- 6. Idempotent usage reservations (before provider call)
create table if not exists public.usage_reservations (
  request_id text primary key,
  user_id uuid not null references public.profiles(id) on delete cascade,
  feature text not null,
  estimated_units integer not null default 1,
  status text not null default 'reserved' check (status in ('reserved', 'settled', 'released')),
  created_at timestamptz not null default now(),
  settled_at timestamptz
);

-- 7. Actual usage ledger
create table if not exists public.usage_ledger (
  id uuid primary key default gen_random_uuid(),
  request_id text not null references public.usage_reservations(request_id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  feature text not null,
  provider text not null,
  model text not null,
  input_tokens integer not null default 0,
  output_tokens integer not null default 0,
  outcome text not null check (outcome in ('completed', 'failed')),
  created_at timestamptz not null default now()
);

-- 8. Provider catalog metadata (NO raw API keys or secrets!)
create table if not exists public.provider_catalog (
  provider_id text primary key,
  display_name text not null,
  supports_streaming boolean not null default true,
  supports_vision boolean not null default false,
  is_enabled boolean not null default false,
  notes text,
  updated_at timestamptz not null default now()
);

-- 9. Feature flags & emergency kill switch
create table if not exists public.feature_flags (
  flag_key text primary key,
  enabled boolean not null default true,
  updated_at timestamptz not null default now()
);

-- 10. Admin roles & audit log
create table if not exists public.admin_roles (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  role text not null check (role in ('owner', 'admin')),
  created_at timestamptz not null default now()
);

create table if not exists public.admin_audit (
  id uuid primary key default gen_random_uuid(),
  actor_user_id uuid references public.profiles(id) on delete set null,
  action text not null,
  target text not null,
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

-- Seed defaults
insert into public.plan_catalog (plan_code, display_name, daily_request_limit, monthly_request_limit, max_output_tokens, allows_power_agent)
values
  ('free', 'Free', 100, 1500, 512, false),
  ('premium', 'Premium', 1000, 20000, 1024, true)
on conflict (plan_code) do nothing;

insert into public.feature_flags (flag_key, enabled)
values
  ('global_ai_enabled', true),
  ('power_agent_enabled', true)
on conflict (flag_key) do nothing;

insert into public.provider_catalog (provider_id, display_name, supports_streaming, supports_vision, is_enabled, notes)
values
  ('nvidia', 'NVIDIA NIM (OpenAI-compatible)', true, false, true, 'Secret stored exclusively in Cloudflare Worker secret NVIDIA_API_KEY')
on conflict (provider_id) do nothing;

-- Jarvis RLS Policies & Atomic Quota Functions

-- Enable RLS on every table
alter table public.profiles enable row level security;
alter table public.devices enable row level security;
alter table public.plan_catalog enable row level security;
alter table public.user_entitlements enable row level security;
alter table public.quota_windows enable row level security;
alter table public.global_quota_windows enable row level security;
alter table public.usage_reservations enable row level security;
alter table public.usage_ledger enable row level security;
alter table public.provider_catalog enable row level security;
alter table public.feature_flags enable row level security;
alter table public.admin_roles enable row level security;
alter table public.admin_audit enable row level security;

-- Read-only own-row policies for authenticated users
create policy "profiles_select_own" on public.profiles
  for select using (auth.uid() = id);

create policy "devices_select_own" on public.devices
  for select using (auth.uid() = user_id);

create policy "entitlements_select_own" on public.user_entitlements
  for select using (auth.uid() = user_id);

create policy "quota_windows_select_own" on public.quota_windows
  for select using (auth.uid() = user_id);

create policy "usage_ledger_select_own" on public.usage_ledger
  for select using (auth.uid() = user_id);

-- No client write policies on entitlements, quotas, usage, provider_catalog, flags, or admin tables.
-- All mutations go through Cloudflare Worker using server-only secret key.

-- Auto-create profile & free entitlement on new signup
create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  insert into public.profiles (id, email)
  values (new.id, new.email)
  on conflict (id) do nothing;

  insert into public.user_entitlements (user_id, plan_code, edition_capability, status)
  values (new.id, 'free', 'standard', 'active')
  on conflict (user_id) do nothing;

  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_auth_user();

-- Atomic, idempotent usage reservation (prevents concurrent overspend)
create or replace function public.reserve_usage(
  p_user_id uuid,
  p_request_id text,
  p_feature text,
  p_estimated_units integer default 1
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_today date := (now() at time zone 'utc')::date;
  v_reset_at timestamptz := ((v_today + 1)::timestamp at time zone 'utc');
  v_ai_enabled boolean;
  v_daily_limit integer := 100;
  v_user_used integer := 0;
  v_global_used integer := 0;
  v_global_ceiling integer := 5000;
  v_existing_status text;
begin
  -- 1. Global emergency kill switch
  select enabled into v_ai_enabled from public.feature_flags where flag_key = 'global_ai_enabled';
  if coalesce(v_ai_enabled, false) = false then
    return jsonb_build_object('allowed', false, 'error_code', 'AI_DISABLED', 'reset_at', v_reset_at);
  end if;

  -- 2. Idempotency check on request_id
  select status into v_existing_status from public.usage_reservations where request_id = p_request_id;
  if v_existing_status is not null then
    return jsonb_build_object('allowed', false, 'error_code', 'QUOTA_EXCEEDED', 'reservation_id', p_request_id, 'reset_at', v_reset_at);
  end if;

  -- 3. Resolve active plan daily limit
  select pc.daily_request_limit into v_daily_limit
  from public.user_entitlements ue
  join public.plan_catalog pc on pc.plan_code = ue.plan_code
  where ue.user_id = p_user_id
    and ue.status = 'active'
    and (ue.valid_until is null or ue.valid_until > now())
    and pc.is_active = true;
  v_daily_limit := coalesce(v_daily_limit, 100);

  -- 4. Lock global window row
  insert into public.global_quota_windows (window_date, requests_used, daily_request_ceiling)
  values (v_today, 0, v_global_ceiling)
  on conflict (window_date) do nothing;

  select requests_used, daily_request_ceiling into v_global_used, v_global_ceiling
  from public.global_quota_windows
  where window_date = v_today
  for update;

  if v_global_used + p_estimated_units > v_global_ceiling then
    return jsonb_build_object('allowed', false, 'error_code', 'GLOBAL_BUDGET_EXHAUSTED', 'remaining_today', 0, 'reset_at', v_reset_at);
  end if;

  -- 5. Lock user window row
  insert into public.quota_windows (user_id, window_date, requests_used, tokens_used)
  values (p_user_id, v_today, 0, 0)
  on conflict (user_id, window_date) do nothing;

  select requests_used into v_user_used
  from public.quota_windows
  where user_id = p_user_id and window_date = v_today
  for update;

  if v_user_used + p_estimated_units > v_daily_limit then
    return jsonb_build_object('allowed', false, 'error_code', 'QUOTA_EXCEEDED', 'remaining_today', greatest(0, v_daily_limit - v_user_used), 'reset_at', v_reset_at);
  end if;

  -- 6. Increment counters & record reservation atomically
  update public.quota_windows
    set requests_used = requests_used + p_estimated_units
    where user_id = p_user_id and window_date = v_today;

  update public.global_quota_windows
    set requests_used = requests_used + p_estimated_units
    where window_date = v_today;

  insert into public.usage_reservations (request_id, user_id, feature, estimated_units, status)
  values (p_request_id, p_user_id, p_feature, p_estimated_units, 'reserved');

  return jsonb_build_object(
    'allowed', true,
    'reservation_id', p_request_id,
    'remaining_today', greatest(0, v_daily_limit - (v_user_used + p_estimated_units)),
    'reset_at', v_reset_at
  );
end;
$$;

-- Settle actual usage after provider call
create or replace function public.settle_usage(
  p_request_id text,
  p_input_tokens integer,
  p_output_tokens integer,
  p_provider text,
  p_model text,
  p_outcome text
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_user_id uuid;
  v_feature text;
  v_today date := (now() at time zone 'utc')::date;
begin
  select user_id, feature into v_user_id, v_feature
  from public.usage_reservations
  where request_id = p_request_id;

  if v_user_id is null then
    return;
  end if;

  update public.usage_reservations
    set status = case when p_outcome = 'completed' then 'settled' else 'released' end,
        settled_at = now()
    where request_id = p_request_id;

  insert into public.usage_ledger (request_id, user_id, feature, provider, model, input_tokens, output_tokens, outcome)
  values (p_request_id, v_user_id, v_feature, p_provider, p_model, greatest(0, p_input_tokens), greatest(0, p_output_tokens), p_outcome);

  if p_outcome = 'completed' then
    update public.quota_windows
      set tokens_used = tokens_used + greatest(0, p_input_tokens + p_output_tokens)
      where user_id = v_user_id and window_date = v_today;
  end if;
end;
$$;

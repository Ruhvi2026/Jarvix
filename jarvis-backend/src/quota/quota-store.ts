import type { AuthenticatedUser, Env, JarvisEdition, UsageReservation } from "../types.ts";

export interface QuotaCheckResult {
  allowed: boolean;
  errorCode?: "QUOTA_EXCEEDED" | "GLOBAL_BUDGET_EXHAUSTED" | "AI_DISABLED";
  reservation?: UsageReservation;
  remainingToday?: number;
  resetAtIso?: string;
}

export interface ResolvedEntitlement {
  plan: string;
  edition: JarvisEdition;
  isActive: boolean;
  dailyRequestLimit: number;
  maxOutputTokens: number;
  powerAgentEnabled: boolean;
  source: "supabase" | "fallback";
}

export interface TodayUsageWindow {
  requestsUsed: number;
  tokensUsed: number;
}

export interface DeviceRegistrationPayload {
  device_id: string;
  app_version: string;
  edition: JarvisEdition;
  android_version: string;
}

const memoryDailyUserCount = new Map<string, number>();
const memorySeenReservations = new Map<string, { dayKey: string; result: QuotaCheckResult }>();
const MAX_MEMORY_RESERVATIONS = 10_000;
let memoryGlobalDailyCount = 0;
let memoryGlobalDayKey = new Date().toISOString().slice(0, 10);

export function nextUtcMidnightIso(): string {
  const now = new Date();
  const next = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1, 0, 0, 0));
  return next.toISOString();
}

function hasSupabaseAdmin(env: Env): env is Env & { SUPABASE_URL: string; SUPABASE_SECRET_KEY: string } {
  return Boolean(env.SUPABASE_URL?.trim() && env.SUPABASE_SECRET_KEY?.trim());
}

function supabaseHeaders(secretKey: string, extra?: Record<string, string>): Record<string, string> {
  return {
    "content-type": "application/json",
    apikey: secretKey,
    authorization: `Bearer ${secretKey}`,
    ...extra
  };
}

interface UserEntitlementRow {
  plan_code?: string;
  edition_capability?: string;
  status?: string;
  valid_until?: string | null;
}

interface PlanCatalogRow {
  plan_code?: string;
  daily_request_limit?: number;
  monthly_request_limit?: number;
  max_output_tokens?: number;
  allows_power_agent?: boolean;
  is_active?: boolean;
}

interface FeatureFlagRow {
  flag_key?: string;
  enabled?: boolean;
}

interface QuotaWindowRow {
  requests_used?: number;
  tokens_used?: number;
}

export function isEntitlementCurrentlyValid(row: Pick<UserEntitlementRow, "status" | "valid_until">): boolean {
  if (row.status !== "active") {
    return false;
  }
  if (row.valid_until === null || row.valid_until === undefined) {
    return true;
  }
  const parsedMs = Date.parse(row.valid_until);
  return Number.isFinite(parsedMs) && parsedMs > Date.now();
}

/**
 * Fetches authoritative user_entitlements, plan_catalog, and feature_flags from Supabase REST
 * when configured, falling back to token/env defaults in local mock mode.
 */
export async function resolveUserEntitlement(env: Env, user: AuthenticatedUser): Promise<ResolvedEntitlement> {
  const defaultDailyLimit = Number.parseInt(env.DAILY_USER_REQUEST_LIMIT ?? "100", 10);
  const defaultMaxTokens = Number.parseInt(env.MAX_OUTPUT_TOKENS_CEILING ?? "1024", 10);

  if (!hasSupabaseAdmin(env)) {
    return {
      plan: user.plan,
      edition: user.edition,
      isActive: true,
      dailyRequestLimit: defaultDailyLimit,
      maxOutputTokens: defaultMaxTokens,
      powerAgentEnabled: true,
      source: "fallback"
    };
  }

  const baseUrl = env.SUPABASE_URL.replace(/\/$/, "");
  const headers = supabaseHeaders(env.SUPABASE_SECRET_KEY, { accept: "application/json" });

  let powerAgentEnabled = true;
  try {
    const flagUrl = `${baseUrl}/rest/v1/feature_flags?flag_key=eq.power_agent_enabled&select=flag_key,enabled&limit=1`;
    const flagResp = await fetch(flagUrl, { method: "GET", headers });
    if (flagResp.ok) {
      const flags = (await flagResp.json()) as FeatureFlagRow[];
      if (Array.isArray(flags) && flags.length > 0 && typeof flags[0]?.enabled === "boolean") {
        powerAgentEnabled = flags[0].enabled;
      }
    }
  } catch {
    // Keep default powerAgentEnabled when optional flag query is unavailable
  }

  const defaultFreeMaxTokens = Math.min(512, defaultMaxTokens);

  try {
    const entUrl = `${baseUrl}/rest/v1/user_entitlements?user_id=eq.${encodeURIComponent(user.id)}&select=plan_code,edition_capability,status,valid_until&limit=1`;
    const entResp = await fetch(entUrl, { method: "GET", headers });
    if (!entResp.ok) {
      return {
        plan: "free",
        edition: "standard",
        isActive: false,
        dailyRequestLimit: defaultDailyLimit,
        maxOutputTokens: defaultFreeMaxTokens,
        powerAgentEnabled,
        source: "supabase"
      };
    }

    const rows = (await entResp.json()) as UserEntitlementRow[];
    const row = Array.isArray(rows) ? rows[0] : undefined;
    if (!row) {
      return {
        plan: "free",
        edition: "standard",
        isActive: true,
        dailyRequestLimit: defaultDailyLimit,
        maxOutputTokens: defaultFreeMaxTokens,
        powerAgentEnabled,
        source: "supabase"
      };
    }

    const valid = isEntitlementCurrentlyValid(row);
    if (!valid) {
      // Expired or revoked entitlements MUST NOT grant power capability or premium limits
      return {
        plan: "free",
        edition: "standard",
        isActive: false,
        dailyRequestLimit: defaultDailyLimit,
        maxOutputTokens: defaultFreeMaxTokens,
        powerAgentEnabled,
        source: "supabase"
      };
    }

    const planCode = row.plan_code?.trim() || "free";
    const edition: JarvisEdition = row.edition_capability === "power" ? "power" : "standard";
    let dailyRequestLimit = defaultDailyLimit;
    let maxOutputTokens = defaultFreeMaxTokens;

    try {
      const planUrl = `${baseUrl}/rest/v1/plan_catalog?plan_code=eq.${encodeURIComponent(planCode)}&select=plan_code,daily_request_limit,monthly_request_limit,max_output_tokens,allows_power_agent,is_active&limit=1`;
      const planResp = await fetch(planUrl, { method: "GET", headers });
      if (planResp.ok) {
        const planRows = (await planResp.json()) as PlanCatalogRow[];
        const planRow = Array.isArray(planRows) ? planRows[0] : undefined;
        if (planRow && planRow.is_active !== false) {
          if (typeof planRow.daily_request_limit === "number" && Number.isFinite(planRow.daily_request_limit)) {
            dailyRequestLimit = planRow.daily_request_limit;
          }
          if (typeof planRow.max_output_tokens === "number" && Number.isFinite(planRow.max_output_tokens)) {
            maxOutputTokens = Math.min(planRow.max_output_tokens, defaultMaxTokens);
          }
        }
      }
    } catch {
      // Keep default limits if plan_catalog query fails
    }

    return {
      plan: planCode,
      edition,
      isActive: true,
      dailyRequestLimit,
      maxOutputTokens,
      powerAgentEnabled,
      source: "supabase"
    };
  } catch {
    return {
      plan: "free",
      edition: "standard",
      isActive: false,
      dailyRequestLimit: defaultDailyLimit,
      maxOutputTokens: defaultFreeMaxTokens,
      powerAgentEnabled,
      source: "supabase"
    };
  }
}

/**
 * Fetches today's UTC quota_windows row for the user when Supabase admin credentials are configured.
 */
export async function fetchTodayUsageWindow(env: Env, userId: string): Promise<TodayUsageWindow> {
  if (!hasSupabaseAdmin(env)) {
    const dayKey = new Date().toISOString().slice(0, 10);
    const used = memoryDailyUserCount.get(`${userId}:${dayKey}`) ?? 0;
    return { requestsUsed: used, tokensUsed: 0 };
  }

  const baseUrl = env.SUPABASE_URL.replace(/\/$/, "");
  const todayDate = new Date().toISOString().slice(0, 10);
  const url = `${baseUrl}/rest/v1/quota_windows?user_id=eq.${encodeURIComponent(userId)}&window_date=eq.${todayDate}&select=requests_used,tokens_used&limit=1`;
  try {
    const resp = await fetch(url, {
      method: "GET",
      headers: supabaseHeaders(env.SUPABASE_SECRET_KEY, { accept: "application/json" })
    });
    if (!resp.ok) {
      return { requestsUsed: 0, tokensUsed: 0 };
    }
    const rows = (await resp.json()) as QuotaWindowRow[];
    const row = Array.isArray(rows) ? rows[0] : undefined;
    return {
      requestsUsed: typeof row?.requests_used === "number" ? row.requests_used : 0,
      tokensUsed: typeof row?.tokens_used === "number" ? row.tokens_used : 0
    };
  } catch {
    return { requestsUsed: 0, tokensUsed: 0 };
  }
}

/**
 * Persists device registration in public.devices (upserted on (user_id, device_id)),
 * ensuring public.profiles(id) exists first so the FK constraint never fails.
 */
export async function registerUserDevice(
  env: Env,
  user: AuthenticatedUser,
  device: DeviceRegistrationPayload
): Promise<{ ok: true } | { ok: false; message: string }> {
  if (!hasSupabaseAdmin(env)) {
    return { ok: true };
  }

  const baseUrl = env.SUPABASE_URL.replace(/\/$/, "");
  try {
    const profileResp = await fetch(`${baseUrl}/rest/v1/profiles?on_conflict=id`, {
      method: "POST",
      headers: supabaseHeaders(env.SUPABASE_SECRET_KEY, {
        Prefer: "resolution=ignore-duplicates,return=minimal"
      }),
      body: JSON.stringify([
        {
          id: user.id,
          email: user.email ?? null
        }
      ])
    });
    if (!profileResp.ok) {
      return { ok: false, message: "Unable to ensure user profile." };
    }

    const deviceResp = await fetch(`${baseUrl}/rest/v1/devices?on_conflict=user_id,device_id`, {
      method: "POST",
      headers: supabaseHeaders(env.SUPABASE_SECRET_KEY, {
        Prefer: "resolution=merge-duplicates,return=minimal"
      }),
      body: JSON.stringify([
        {
          user_id: user.id,
          device_id: device.device_id,
          edition: device.edition,
          app_version: device.app_version,
          android_version: device.android_version,
          last_seen_at: new Date().toISOString()
        }
      ])
    });
    if (!deviceResp.ok) {
      return { ok: false, message: "Unable to persist device registration." };
    }

    return { ok: true };
  } catch {
    return { ok: false, message: "Device registration service unavailable." };
  }
}

function reserveInMemory(
  env: Env,
  userId: string,
  requestId: string,
  estimatedUnits: number
): QuotaCheckResult {
  const userLimit = Number.parseInt(env.DAILY_USER_REQUEST_LIMIT ?? "100", 10);
  const globalLimit = Number.parseInt(env.GLOBAL_DAILY_REQUEST_LIMIT ?? "5000", 10);
  const dayKey = new Date().toISOString().slice(0, 10);

  if (memoryGlobalDayKey !== dayKey) {
    memoryGlobalDayKey = dayKey;
    memoryGlobalDailyCount = 0;
    memoryDailyUserCount.clear();
    memorySeenReservations.clear();
  }

  const reservationKey = `${userId}:${requestId}`;
  const existing = memorySeenReservations.get(reservationKey);
  if (existing && existing.dayKey === dayKey) {
    return existing.result;
  }

  const key = `${userId}:${dayKey}`;
  const currentUser = memoryDailyUserCount.get(key) ?? 0;

  if (memoryGlobalDailyCount >= globalLimit) {
    return { allowed: false, errorCode: "GLOBAL_BUDGET_EXHAUSTED", resetAtIso: nextUtcMidnightIso() };
  }
  if (currentUser >= userLimit) {
    return { allowed: false, errorCode: "QUOTA_EXCEEDED", remainingToday: 0, resetAtIso: nextUtcMidnightIso() };
  }

  memoryDailyUserCount.set(key, currentUser + 1);
  memoryGlobalDailyCount += 1;

  if (memorySeenReservations.size >= MAX_MEMORY_RESERVATIONS) {
    for (const [k, v] of memorySeenReservations) {
      if (v.dayKey !== dayKey) {
        memorySeenReservations.delete(k);
      }
    }
    while (memorySeenReservations.size >= MAX_MEMORY_RESERVATIONS) {
      const oldestKey = memorySeenReservations.keys().next().value;
      if (oldestKey === undefined) break;
      memorySeenReservations.delete(oldestKey);
    }
  }

  const result: QuotaCheckResult = {
    allowed: true,
    reservation: {
      reservationId: requestId,
      requestId,
      userId,
      estimatedUnits,
      resetAtIso: nextUtcMidnightIso()
    },
    remainingToday: userLimit - (currentUser + 1),
    resetAtIso: nextUtcMidnightIso()
  };
  memorySeenReservations.set(reservationKey, { dayKey, result });
  return result;
}

/**
 * Reserves quota atomically via Supabase Postgres RPC when configured,
 * or via an in-memory fail-closed limiter during local/mock unit tests.
 */
export async function reserveUsage(
  env: Env,
  userId: string,
  requestId: string,
  feature: string,
  estimatedUnits: number
): Promise<QuotaCheckResult> {
  if (env.GLOBAL_AI_ENABLED === "false") {
    return { allowed: false, errorCode: "AI_DISABLED" };
  }

  if (!hasSupabaseAdmin(env) && env.ENVIRONMENT === "production") {
    return { allowed: false, errorCode: "GLOBAL_BUDGET_EXHAUSTED", resetAtIso: nextUtcMidnightIso() };
  }

  if (hasSupabaseAdmin(env)) {
    const rpcUrl = `${env.SUPABASE_URL.replace(/\/$/, "")}/rest/v1/rpc/reserve_usage`;
    try {
      const resp = await fetch(rpcUrl, {
        method: "POST",
        headers: supabaseHeaders(env.SUPABASE_SECRET_KEY),
        body: JSON.stringify({
          p_user_id: userId,
          p_request_id: requestId,
          p_feature: feature,
          p_estimated_units: estimatedUnits
        })
      });
      if (!resp.ok) {
        if (env.ENVIRONMENT === "production") {
          return { allowed: false, errorCode: "GLOBAL_BUDGET_EXHAUSTED", resetAtIso: nextUtcMidnightIso() };
        }
      } else {
        const data = (await resp.json()) as {
          allowed?: boolean;
          error_code?: QuotaCheckResult["errorCode"];
          reservation_id?: string;
          remaining_today?: number;
          reset_at?: string;
        };
        if (!data.allowed) {
          return {
            allowed: false,
            errorCode: data.error_code ?? "QUOTA_EXCEEDED",
            remainingToday: data.remaining_today ?? 0,
            resetAtIso: data.reset_at ?? nextUtcMidnightIso()
          };
        }
        return {
          allowed: true,
          reservation: {
            reservationId: data.reservation_id ?? requestId,
            requestId,
            userId,
            estimatedUnits,
            resetAtIso: data.reset_at ?? nextUtcMidnightIso()
          },
          remainingToday: data.remaining_today,
          resetAtIso: data.reset_at ?? nextUtcMidnightIso()
        };
      }
    } catch {
      // Fail closed if database reservation call fails in production
      if (env.ENVIRONMENT === "production") {
        return { allowed: false, errorCode: "GLOBAL_BUDGET_EXHAUSTED", resetAtIso: nextUtcMidnightIso() };
      }
    }
  }

  // Local/unit-test fallback limiter (never reached in production)
  return reserveInMemory(env, userId, requestId, estimatedUnits);
}

export async function settleUsage(
  env: Env,
  requestId: string,
  actualInputTokens: number,
  actualOutputTokens: number,
  provider: string,
  model: string,
  outcome: "completed" | "failed"
): Promise<void> {
  if (!hasSupabaseAdmin(env)) return;
  const rpcUrl = `${env.SUPABASE_URL.replace(/\/$/, "")}/rest/v1/rpc/settle_usage`;
  try {
    await fetch(rpcUrl, {
      method: "POST",
      headers: supabaseHeaders(env.SUPABASE_SECRET_KEY),
      body: JSON.stringify({
        p_request_id: requestId,
        p_input_tokens: actualInputTokens,
        p_output_tokens: actualOutputTokens,
        p_provider: provider,
        p_model: model,
        p_outcome: outcome
      })
    });
  } catch {
    // Settlement errors are handled by reconciliation jobs; never leak details to client
  }
}

export function resetMemoryQuotaForTests(): void {
  memoryDailyUserCount.clear();
  memorySeenReservations.clear();
  memoryGlobalDailyCount = 0;
  memoryGlobalDayKey = new Date().toISOString().slice(0, 10);
}

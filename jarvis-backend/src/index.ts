import { selectProviderAdapter } from "./ai/router.ts";
import { verifySupabaseAuth } from "./auth/verify-supabase-jwt.ts";
import { logEvent } from "./logging/logger.ts";
import {
  fetchTodayUsageWindow,
  nextUtcMidnightIso,
  registerUserDevice,
  reserveUsage,
  resolveUserEntitlement,
  settleUsage
} from "./quota/quota-store.ts";
import { errorResponse, jsonResponse, type Env } from "./types.ts";
import { validateAiGenerateRequest, validateDeviceRegisterBody } from "./validation/requests.ts";

function getRequestId(request: Request): string {
  return request.headers.get("x-request-id")?.trim().slice(0, 128) || crypto.randomUUID();
}

export async function handleRequest(request: Request, env: Env): Promise<Response> {
  const startMs = Date.now();
  const url = new URL(request.url);
  const path = url.pathname;
  const method = request.method.toUpperCase();
  const requestId = getRequestId(request);

  // Public health check — reveals zero secrets or internal config
  if (method === "GET" && path === "/v1/health") {
    return jsonResponse(
      {
        status: "ok",
        service: "jarvis-api-gateway",
        ai_enabled: env.GLOBAL_AI_ENABLED !== "false"
      },
      200,
      requestId
    );
  }

  // All remaining routes require verified Supabase JWT
  const auth = await verifySupabaseAuth(request, env);
  if (!auth.ok) {
    logEvent({ requestId, event: "auth_rejected", status: 401, errorCode: "UNAUTHORIZED" });
    return errorResponse(requestId, "UNAUTHORIZED", auth.message, 401);
  }
  const user = auth.user;

  if (method === "GET" && path === "/v1/me") {
    const entitlement = await resolveUserEntitlement(env, user);
    const powerAllowed =
      entitlement.isActive && entitlement.edition === "power" && entitlement.powerAgentEnabled;
    return jsonResponse(
      {
        request_id: requestId,
        user: {
          id: user.id,
          email: user.email ?? null,
          plan: entitlement.plan,
          edition: entitlement.edition,
          capabilities: {
            chat: true,
            agent_step: powerAllowed,
            vision_step: powerAllowed
          }
        }
      },
      200,
      requestId
    );
  }

  if (method === "GET" && path === "/v1/usage") {
    const [entitlement, windowUsage] = await Promise.all([
      resolveUserEntitlement(env, user),
      fetchTodayUsageWindow(env, user.id)
    ]);
    const remainingToday = Math.max(0, entitlement.dailyRequestLimit - windowUsage.requestsUsed);
    return jsonResponse(
      {
        request_id: requestId,
        plan: entitlement.plan,
        edition: entitlement.edition,
        daily_request_limit: entitlement.dailyRequestLimit,
        requests_used: windowUsage.requestsUsed,
        tokens_used: windowUsage.tokensUsed,
        remaining_today: remainingToday,
        reset_at: nextUtcMidnightIso()
      },
      200,
      requestId
    );
  }

  if (method === "POST" && path === "/v1/devices/register") {
    let raw: unknown;
    try {
      raw = await request.json();
    } catch {
      return errorResponse(requestId, "BAD_REQUEST", "Invalid JSON body.", 400);
    }
    const parsed = validateDeviceRegisterBody(raw);
    if (!parsed.ok) {
      return errorResponse(requestId, "BAD_REQUEST", parsed.message, 400);
    }
    const reg = await registerUserDevice(env, user, parsed.value);
    if (!reg.ok) {
      logEvent({
        requestId,
        event: "device_register_failed",
        userId: user.id,
        status: 500,
        errorCode: "INTERNAL_ERROR"
      });
      return errorResponse(requestId, "INTERNAL_ERROR", reg.message, 500);
    }
    logEvent({
      requestId,
      event: "device_registered",
      userId: user.id,
      status: 200
    });
    return jsonResponse(
      {
        request_id: requestId,
        status: "registered",
        device_id: parsed.value.device_id,
        edition: parsed.value.edition
      },
      200,
      requestId
    );
  }

  if (method === "POST" && (path === "/v1/ai/generate" || path === "/v1/ai/stream")) {
    const maxBytes = Number.parseInt(env.MAX_REQUEST_BODY_BYTES ?? "2097152", 10);
    const contentLength = Number.parseInt(request.headers.get("content-length") ?? "0", 10);
    if (contentLength > maxBytes) {
      return errorResponse(requestId, "REQUEST_TOO_LARGE", "Request body exceeds size limit.", 413);
    }
    const rawText = await request.text();
    if (rawText.length > maxBytes) {
      return errorResponse(requestId, "REQUEST_TOO_LARGE", "Request body exceeds size limit.", 413);
    }

    let rawJson: unknown;
    try {
      rawJson = JSON.parse(rawText);
    } catch {
      return errorResponse(requestId, "BAD_REQUEST", "Invalid JSON payload.", 400);
    }

    const tokenCeiling = Number.parseInt(env.MAX_OUTPUT_TOKENS_CEILING ?? "1024", 10);
    const validated = validateAiGenerateRequest(rawJson, tokenCeiling);
    if (!validated.ok) {
      return errorResponse(requestId, "BAD_REQUEST", validated.message, 400);
    }
    const aiReq = validated.value;
    const entitlement = await resolveUserEntitlement(env, user);
    aiReq.limits = {
      ...aiReq.limits,
      max_output_tokens: Math.min(aiReq.limits?.max_output_tokens ?? 512, entitlement.maxOutputTokens)
    };

    const requiresPower = aiReq.feature === "agent_step" || aiReq.feature === "vision_step";
    if (requiresPower) {
      const hasSupabase = Boolean(env.SUPABASE_URL?.trim() && env.SUPABASE_SECRET_KEY?.trim());
      if (hasSupabase) {
        if (!entitlement.isActive || entitlement.edition !== "power" || !entitlement.powerAgentEnabled) {
          logEvent({
            requestId: aiReq.request_id,
            event: "capability_forbidden",
            userId: user.id,
            feature: aiReq.feature,
            status: 403,
            errorCode: "FORBIDDEN"
          });
          return errorResponse(
            aiReq.request_id,
            "FORBIDDEN",
            "Active Power edition entitlement is required for this feature.",
            403
          );
        }
      } else if (env.ENVIRONMENT === "production") {
        logEvent({
          requestId: aiReq.request_id,
          event: "capability_forbidden",
          userId: user.id,
          feature: aiReq.feature,
          status: 403,
          errorCode: "FORBIDDEN"
        });
        return errorResponse(
          aiReq.request_id,
          "FORBIDDEN",
          "Active Power edition entitlement is required for this feature.",
          403
        );
      }
    }

    // Emergency kill-switch + atomic quota reservation BEFORE calling any provider
    const reservation = await reserveUsage(env, user.id, aiReq.request_id, aiReq.feature, 1);
    if (!reservation.allowed) {
      const code = reservation.errorCode ?? "QUOTA_EXCEEDED";
      const status = code === "AI_DISABLED" ? 503 : 429;
      logEvent({
        requestId: aiReq.request_id,
        event: "quota_blocked",
        userId: user.id,
        feature: aiReq.feature,
        status,
        errorCode: code
      });
      return errorResponse(
        aiReq.request_id,
        code,
        code === "AI_DISABLED"
          ? "Jarvis AI service is temporarily paused."
          : "Usage limit reached. Please retry after reset.",
        status
      );
    }

    const adapter = selectProviderAdapter(env);
    try {
      if (path === "/v1/ai/stream") {
        const resp = await adapter.stream(aiReq, env);
        await settleUsage(env, aiReq.request_id, Math.ceil(aiReq.input.text.length / 4), 0, adapter.id, env.NVIDIA_MODEL ?? "mock", "completed");
        logEvent({
          requestId: aiReq.request_id,
          event: "ai_stream",
          userId: user.id,
          feature: aiReq.feature,
          provider: adapter.id,
          status: 200,
          latencyMs: Date.now() - startMs
        });
        return resp;
      }

      const result = await adapter.generate(aiReq, env);
      await settleUsage(
        env,
        aiReq.request_id,
        result.inputTokens,
        result.outputTokens,
        result.provider,
        result.model,
        "completed"
      );
      logEvent({
        requestId: aiReq.request_id,
        event: "ai_generate",
        userId: user.id,
        feature: aiReq.feature,
        provider: result.provider,
        status: 200,
        latencyMs: Date.now() - startMs
      });
      return jsonResponse(
        {
          request_id: aiReq.request_id,
          status: "completed",
          text: result.text,
          usage: {
            input_tokens: result.inputTokens,
            output_tokens: result.outputTokens,
            remaining_today: reservation.remainingToday ?? null,
            reset_at: reservation.resetAtIso ?? null
          }
        },
        200,
        aiReq.request_id
      );
    } catch {
      await settleUsage(env, aiReq.request_id, 0, 0, adapter.id, env.NVIDIA_MODEL ?? "unknown", "failed");
      logEvent({
        requestId: aiReq.request_id,
        event: "provider_error",
        userId: user.id,
        feature: aiReq.feature,
        provider: adapter.id,
        status: 502,
        errorCode: "PROVIDER_UNAVAILABLE",
        latencyMs: Date.now() - startMs
      });
      return errorResponse(aiReq.request_id, "PROVIDER_UNAVAILABLE", "AI service is temporarily unavailable.", 502);
    }
  }

  return errorResponse(requestId, "NOT_FOUND", "Endpoint not found.", 404);
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    return handleRequest(request, env);
  }
};

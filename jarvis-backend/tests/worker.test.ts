import assert from "node:assert/strict";
import test from "node:test";
import { handleRequest } from "../src/index.ts";
import { resetJwksCacheForTests } from "../src/auth/verify-supabase-jwt.ts";
import { reserveUsage, resetMemoryQuotaForTests } from "../src/quota/quota-store.ts";
import type { Env } from "../src/types.ts";

function toBase64Url(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (const b of bytes) binary += String.fromCharCode(b);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function createTestJwt(
  privateKey: CryptoKey,
  payload: Record<string, unknown>,
  kid = "test-kid-1"
): Promise<string> {
  const header = toBase64Url(JSON.stringify({ alg: "RS256", typ: "JWT", kid }));
  const body = toBase64Url(JSON.stringify(payload));
  const sig = new Uint8Array(
    await crypto.subtle.sign("RSASSA-PKCS1-v1_5", privateKey, new TextEncoder().encode(`${header}.${body}`))
  );
  return `${header}.${body}.${toBase64Url(sig)}`;
}

async function setupSignedEnv() {
  resetJwksCacheForTests();
  resetMemoryQuotaForTests();
  const keyPair = await crypto.subtle.generateKey(
    { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" },
    true,
    ["sign", "verify"]
  );
  const publicJwk = (await crypto.subtle.exportKey("jwk", keyPair.publicKey)) as JsonWebKey & { kid?: string; alg?: string };
  publicJwk.kid = "test-kid-1";
  publicJwk.alg = "RS256";

  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url: RequestInfo | URL, init?: RequestInit) => {
    if (String(url).includes(".well-known/jwks.json")) {
      return new Response(JSON.stringify({ keys: [publicJwk] }), {
        status: 200,
        headers: { "content-type": "application/json" }
      });
    }
    return originalFetch(url, init);
  };

  const env: Env = {
    ENVIRONMENT: "development",
    AI_PROVIDER_MODE: "mock",
    GLOBAL_AI_ENABLED: "true",
    SUPABASE_URL: "https://example.supabase.co",
    SUPABASE_JWKS_URL: "https://example.supabase.co/auth/v1/.well-known/jwks.json",
    DAILY_USER_REQUEST_LIMIT: "2",
    GLOBAL_DAILY_REQUEST_LIMIT: "10"
  };

  return {
    env,
    privateKey: keyPair.privateKey,
    restore: () => {
      globalThis.fetch = originalFetch;
    }
  };
}

test("GET /v1/health is public and exposes no secrets", async () => {
  const { env, restore } = await setupSignedEnv();
  try {
    const resp = await handleRequest(new Request("https://api.example/v1/health"), env);
    assert.equal(resp.status, 200);
    const data = (await resp.json()) as Record<string, unknown>;
    assert.equal(data.status, "ok");
    assert.equal(data.service, "jarvis-api-gateway");
    assert.equal("SUPABASE_SECRET_KEY" in data, false);
  } finally {
    restore();
  }
});

test("Protected routes reject missing or expired JWTs with 401", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  try {
    const missing = await handleRequest(new Request("https://api.example/v1/me"), env);
    assert.equal(missing.status, 401);

    const expiredJwt = await createTestJwt(privateKey, {
      sub: "user-123",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) - 60
    });
    const expired = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${expiredJwt}` } }),
      env
    );
    assert.equal(expired.status, 401);
  } finally {
    restore();
  }
});

test("POST /v1/ai/generate validates JWT, returns mock output, and enforces daily quota", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  try {
    const jwt = await createTestJwt(privateKey, {
      sub: "user-abc",
      email: "user@example.com",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });

    const makeReq = (id: string) =>
      handleRequest(
        new Request("https://api.example/v1/ai/generate", {
          method: "POST",
          headers: { authorization: `Bearer ${jwt}`, "content-type": "application/json" },
          body: JSON.stringify({
            request_id: id,
            feature: "chat",
            input: { text: "Hello Jarvis" },
            limits: { max_output_tokens: 128 }
          })
        }),
        env
      );

    const r1 = await makeReq("req-00000001");
    assert.equal(r1.status, 200);
    const d1 = (await r1.json()) as { status: string; text: string; usage: { remaining_today: number } };
    assert.equal(d1.status, "completed");
    assert.ok(d1.text.includes("Jarvis mock reply"));
    assert.equal(d1.usage.remaining_today, 1);

    const r2 = await makeReq("req-00000002");
    assert.equal(r2.status, 200);

    const r3 = await makeReq("req-00000003");
    assert.equal(r3.status, 429);
    const d3 = (await r3.json()) as { error_code: string };
    assert.equal(d3.error_code, "QUOTA_EXCEEDED");
  } finally {
    restore();
  }
});

test("Emergency kill switch returns 503 AI_DISABLED", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  try {
    env.GLOBAL_AI_ENABLED = "false";
    const jwt = await createTestJwt(privateKey, {
      sub: "user-abc",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    const resp = await handleRequest(
      new Request("https://api.example/v1/ai/generate", {
        method: "POST",
        headers: { authorization: `Bearer ${jwt}`, "content-type": "application/json" },
        body: JSON.stringify({
          request_id: "req-kill-0001",
          feature: "chat",
          input: { text: "Hello" }
        })
      }),
      env
    );
    assert.equal(resp.status, 503);
    const body = (await resp.json()) as { error_code: string };
    assert.equal(body.error_code, "AI_DISABLED");
  } finally {
    restore();
  }
});

test("Missing or mismatched JWT issuer is rejected when SUPABASE_URL is configured", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  try {
    const noIssJwt = await createTestJwt(privateKey, {
      sub: "user-no-iss",
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    const rNoIss = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${noIssJwt}` } }),
      env
    );
    assert.equal(rNoIss.status, 401);

    const wrongIssJwt = await createTestJwt(privateKey, {
      sub: "user-wrong-iss",
      iss: "https://evil.example/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    const rWrongIss = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${wrongIssJwt}` } }),
      env
    );
    assert.equal(rWrongIss.status, 401);
  } finally {
    restore();
  }
});

test("agent_step and vision_step enforce active non-expired power entitlement and power_agent_enabled", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  const originalFetch = globalThis.fetch;
  let entitlementRow: Record<string, unknown> = {
    plan_code: "free",
    edition_capability: "standard",
    status: "active",
    valid_until: null
  };
  let powerAgentFlag = true;

  try {
    env.SUPABASE_SECRET_KEY = "test-secret-key";
    globalThis.fetch = async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target.includes("/rest/v1/feature_flags")) {
        return new Response(JSON.stringify([{ flag_key: "power_agent_enabled", enabled: powerAgentFlag }]), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/user_entitlements")) {
        return new Response(JSON.stringify([entitlementRow]), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/plan_catalog")) {
        return new Response(
          JSON.stringify([
            {
              plan_code: entitlementRow.plan_code,
              daily_request_limit: entitlementRow.plan_code === "premium" ? 1000 : 100,
              max_output_tokens: 1024,
              allows_power_agent: entitlementRow.edition_capability === "power",
              is_active: true
            }
          ]),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      if (target.includes("/rest/v1/rpc/reserve_usage")) {
        return new Response(JSON.stringify({ allowed: true, reservation_id: "res-1", remaining_today: 99 }), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/rpc/settle_usage")) {
        return new Response(null, { status: 204 });
      }
      return originalFetch(url, init);
    };

    const jwt = await createTestJwt(privateKey, {
      sub: "user-ent-1",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });

    const callFeature = (path: "/v1/ai/generate" | "/v1/ai/stream", feature: "agent_step" | "vision_step", id: string) =>
      handleRequest(
        new Request(`https://api.example${path}`, {
          method: "POST",
          headers: { authorization: `Bearer ${jwt}`, "content-type": "application/json" },
          body: JSON.stringify({
            request_id: id,
            feature,
            input: { text: "Inspect screen" }
          })
        }),
        env
      );

    // 1. Standard entitlement -> 403 FORBIDDEN on both generate and stream
    const stdGen = await callFeature("/v1/ai/generate", "agent_step", "req-cap-std-1");
    assert.equal(stdGen.status, 403);
    assert.equal(((await stdGen.json()) as { error_code: string }).error_code, "FORBIDDEN");

    const stdStream = await callFeature("/v1/ai/stream", "vision_step", "req-cap-std-2");
    assert.equal(stdStream.status, 403);

    // 2. Expired power entitlement -> 403 FORBIDDEN
    entitlementRow = {
      plan_code: "premium",
      edition_capability: "power",
      status: "active",
      valid_until: new Date(Date.now() - 60_000).toISOString()
    };
    const expResp = await callFeature("/v1/ai/generate", "agent_step", "req-cap-exp-1");
    assert.equal(expResp.status, 403);

    // 3. Revoked power entitlement -> 403 FORBIDDEN
    entitlementRow = {
      plan_code: "premium",
      edition_capability: "power",
      status: "revoked",
      valid_until: null
    };
    const revResp = await callFeature("/v1/ai/generate", "vision_step", "req-cap-rev-1");
    assert.equal(revResp.status, 403);

    // 4. Active power entitlement but power_agent_enabled=false -> 403 FORBIDDEN
    entitlementRow = {
      plan_code: "premium",
      edition_capability: "power",
      status: "active",
      valid_until: new Date(Date.now() + 3_600_000).toISOString()
    };
    powerAgentFlag = false;
    const flagOffResp = await callFeature("/v1/ai/generate", "agent_step", "req-cap-flag-1");
    assert.equal(flagOffResp.status, 403);

    // 5. Active non-expired power entitlement with flag enabled -> 200 OK
    powerAgentFlag = true;
    const okGen = await callFeature("/v1/ai/generate", "agent_step", "req-cap-ok-1");
    assert.equal(okGen.status, 200);
    const okStream = await callFeature("/v1/ai/stream", "vision_step", "req-cap-ok-2");
    assert.equal(okStream.status, 200);
  } finally {
    globalThis.fetch = originalFetch;
    restore();
  }
});

test("reserveUsage fails closed in production when Supabase RPC returns non-OK HTTP status", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  const originalFetch = globalThis.fetch;
  try {
    env.ENVIRONMENT = "production";
    env.SUPABASE_SECRET_KEY = "test-secret-key";
    globalThis.fetch = async (url: RequestInfo | URL, init?: RequestInit) => {
      if (String(url).includes("/rest/v1/rpc/reserve_usage")) {
        return new Response(JSON.stringify({ message: "db error" }), {
          status: 500,
          headers: { "content-type": "application/json" }
        });
      }
      return originalFetch(url, init);
    };

    const jwt = await createTestJwt(privateKey, {
      sub: "user-prod-1",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    const resp = await handleRequest(
      new Request("https://api.example/v1/ai/generate", {
        method: "POST",
        headers: { authorization: `Bearer ${jwt}`, "content-type": "application/json" },
        body: JSON.stringify({
          request_id: "req-prod-failclosed-1",
          feature: "chat",
          input: { text: "Hello" }
        })
      }),
      env
    );
    assert.equal(resp.status, 429);
    const body = (await resp.json()) as { error_code: string };
    assert.equal(body.error_code, "GLOBAL_BUDGET_EXHAUSTED");
  } finally {
    globalThis.fetch = originalFetch;
    restore();
  }
});

test("/v1/devices/register persists profile+device and /v1/me + /v1/usage reflect Supabase rows", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  const originalFetch = globalThis.fetch;
  const calls: Array<{ url: string; method: string; prefer: string | null; body: string | null }> = [];
  let entRow: Record<string, unknown> = {
    plan_code: "premium",
    edition_capability: "power",
    status: "active",
    valid_until: new Date(Date.now() + 86_400_000).toISOString()
  };

  try {
    env.SUPABASE_SECRET_KEY = "test-secret-key";
    env.DAILY_USER_REQUEST_LIMIT = "100";
    globalThis.fetch = async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target.includes("/rest/v1/")) {
        const headers = new Headers(init?.headers);
        calls.push({
          url: target,
          method: init?.method ?? "GET",
          prefer: headers.get("Prefer"),
          body: typeof init?.body === "string" ? init.body : null
        });
      }
      if (target.includes("/rest/v1/profiles")) {
        return new Response(null, { status: 201 });
      }
      if (target.includes("/rest/v1/devices")) {
        return new Response(null, { status: 201 });
      }
      if (target.includes("/rest/v1/feature_flags")) {
        return new Response(JSON.stringify([{ flag_key: "power_agent_enabled", enabled: true }]), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/user_entitlements")) {
        return new Response(JSON.stringify([entRow]), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/plan_catalog")) {
        return new Response(
          JSON.stringify([
            {
              plan_code: "premium",
              daily_request_limit: 1000,
              monthly_request_limit: 20000,
              max_output_tokens: 1024,
              allows_power_agent: true,
              is_active: true
            }
          ]),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      if (target.includes("/rest/v1/quota_windows")) {
        return new Response(JSON.stringify([{ requests_used: 14, tokens_used: 3200 }]), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      return originalFetch(url, init);
    };

    const jwt = await createTestJwt(privateKey, {
      sub: "user-sync-1",
      email: "sync@example.com",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });

    // 1. Register device ensures profiles FK first then upserts devices
    const regResp = await handleRequest(
      new Request("https://api.example/v1/devices/register", {
        method: "POST",
        headers: { authorization: `Bearer ${jwt}`, "content-type": "application/json" },
        body: JSON.stringify({
          device_id: "device-uuid-123456",
          app_version: "1.0.0",
          edition: "power",
          android_version: "15"
        })
      }),
      env
    );
    assert.equal(regResp.status, 200);
    const profileCall = calls.find((c) => c.url.includes("/rest/v1/profiles"));
    const deviceCall = calls.find((c) => c.url.includes("/rest/v1/devices"));
    assert.ok(profileCall);
    assert.ok(profileCall.prefer?.includes("resolution=ignore-duplicates"));
    assert.ok(deviceCall);
    assert.ok(deviceCall.url.includes("on_conflict=user_id,device_id"));
    assert.ok(deviceCall.prefer?.includes("resolution=merge-duplicates"));
    assert.ok(deviceCall.body?.includes("device-uuid-123456"));

    // 2. /v1/me and /v1/usage reflect active premium+power entitlement and quota_windows
    const meResp = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${jwt}` } }),
      env
    );
    assert.equal(meResp.status, 200);
    const meBody = (await meResp.json()) as {
      user: { plan: string; edition: string; capabilities: { agent_step: boolean; vision_step: boolean } };
    };
    assert.equal(meBody.user.plan, "premium");
    assert.equal(meBody.user.edition, "power");
    assert.equal(meBody.user.capabilities.agent_step, true);
    assert.equal(meBody.user.capabilities.vision_step, true);

    const usageResp = await handleRequest(
      new Request("https://api.example/v1/usage", { headers: { authorization: `Bearer ${jwt}` } }),
      env
    );
    assert.equal(usageResp.status, 200);
    const usageBody = (await usageResp.json()) as {
      plan: string;
      daily_request_limit: number;
      requests_used: number;
      tokens_used: number;
      remaining_today: number;
    };
    assert.equal(usageBody.plan, "premium");
    assert.equal(usageBody.daily_request_limit, 1000);
    assert.equal(usageBody.requests_used, 14);
    assert.equal(usageBody.tokens_used, 3200);
    assert.equal(usageBody.remaining_today, 986);

    // 3. Expired entitlement downgrades /v1/me and /v1/usage to free/standard & default limit
    entRow = {
      plan_code: "premium",
      edition_capability: "power",
      status: "active",
      valid_until: new Date(Date.now() - 10_000).toISOString()
    };
    const meExpired = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${jwt}` } }),
      env
    );
    const meExpBody = (await meExpired.json()) as {
      user: { plan: string; edition: string; capabilities: { agent_step: boolean } };
    };
    assert.equal(meExpBody.user.plan, "free");
    assert.equal(meExpBody.user.edition, "standard");
    assert.equal(meExpBody.user.capabilities.agent_step, false);

    const usageExpired = await handleRequest(
      new Request("https://api.example/v1/usage", { headers: { authorization: `Bearer ${jwt}` } }),
      env
    );
    const usageExpBody = (await usageExpired.json()) as { plan: string; daily_request_limit: number };
    assert.equal(usageExpBody.plan, "free");
    assert.equal(usageExpBody.daily_request_limit, 100);
  } finally {
    globalThis.fetch = originalFetch;
    restore();
  }
});

test("Malformed JWT signature and mismatched JWK return 401 instead of throwing", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  try {
    const validJwt = await createTestJwt(privateKey, {
      sub: "user-sig-1",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    const [hdr, payload] = validJwt.split(".");

    const malformedResp = await handleRequest(
      new Request("https://api.example/v1/me", {
        headers: { authorization: `Bearer ${hdr}.${payload}.!!!` }
      }),
      env
    );
    assert.equal(malformedResp.status, 401);
    const malformedBody = (await malformedResp.json()) as { error_code: string };
    assert.equal(malformedBody.error_code, "UNAUTHORIZED");

    // Mismatched JWK kty/alg (e.g., EC key advertised for RS256 header) also returns 401 cleanly
    resetJwksCacheForTests();
    const originalFetch = globalThis.fetch;
    globalThis.fetch = async (url: RequestInfo | URL, init?: RequestInit) => {
      if (String(url).includes(".well-known/jwks.json")) {
        return new Response(
          JSON.stringify({ keys: [{ kty: "EC", crv: "P-256", x: "AQAB", y: "AQAB", kid: "test-kid-1", alg: "RS256" }] }),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      return originalFetch(url, init);
    };
    const mismatchResp = await handleRequest(
      new Request("https://api.example/v1/me", {
        headers: { authorization: `Bearer ${validJwt}` }
      }),
      env
    );
    assert.equal(mismatchResp.status, 401);
  } finally {
    restore();
  }
});

test("JWT nbf claim rejects future or malformed nbf with 401 and accepts past nbf", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  try {
    const now = Math.floor(Date.now() / 1000);

    const futureNbfJwt = await createTestJwt(privateKey, {
      sub: "user-nbf-1",
      iss: "https://example.supabase.co/auth/v1",
      nbf: now + 7200,
      exp: now + 10800
    });
    const futureResp = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${futureNbfJwt}` } }),
      env
    );
    assert.equal(futureResp.status, 401);

    const badNbfJwt = await createTestJwt(privateKey, {
      sub: "user-nbf-2",
      iss: "https://example.supabase.co/auth/v1",
      nbf: "not-a-number",
      exp: now + 3600
    });
    const badResp = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${badNbfJwt}` } }),
      env
    );
    assert.equal(badResp.status, 401);

    const validNbfJwt = await createTestJwt(privateKey, {
      sub: "user-nbf-3",
      iss: "https://example.supabase.co/auth/v1",
      nbf: now - 60,
      exp: now + 3600
    });
    const validResp = await handleRequest(
      new Request("https://api.example/v1/me", { headers: { authorization: `Bearer ${validNbfJwt}` } }),
      env
    );
    assert.equal(validResp.status, 200);
  } finally {
    restore();
  }
});

test("free user max_output_tokens is clamped to 512 before calling NVIDIA on generate and stream", async () => {
  const { env, privateKey, restore } = await setupSignedEnv();
  const originalFetch = globalThis.fetch;
  const nvidiaMaxTokens: number[] = [];
  let planCode = "free";

  try {
    env.AI_PROVIDER_MODE = "nvidia";
    env.NVIDIA_API_KEY = "test-nvidia-key";
    env.NVIDIA_API_BASE_URL = "https://nvidia.example/v1";
    env.SUPABASE_SECRET_KEY = "test-secret-key";

    globalThis.fetch = async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target.includes("/rest/v1/feature_flags")) {
        return new Response(JSON.stringify([{ flag_key: "power_agent_enabled", enabled: true }]), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/user_entitlements")) {
        return new Response(
          JSON.stringify([
            {
              plan_code: planCode,
              edition_capability: planCode === "premium" ? "power" : "standard",
              status: "active",
              valid_until: null
            }
          ]),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      if (target.includes("/rest/v1/plan_catalog")) {
        return new Response(
          JSON.stringify([
            {
              plan_code: planCode,
              daily_request_limit: planCode === "premium" ? 1000 : 100,
              max_output_tokens: planCode === "premium" ? 1024 : 512,
              allows_power_agent: planCode === "premium",
              is_active: true
            }
          ]),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      if (target.includes("/rest/v1/rpc/reserve_usage")) {
        return new Response(JSON.stringify({ allowed: true, reservation_id: "res-clamp", remaining_today: 99 }), {
          status: 200,
          headers: { "content-type": "application/json" }
        });
      }
      if (target.includes("/rest/v1/rpc/settle_usage")) {
        return new Response(null, { status: 204 });
      }
      if (target.includes("https://nvidia.example/v1/chat/completions")) {
        const body = JSON.parse(String(init?.body ?? "{}")) as { max_tokens: number; stream?: boolean };
        nvidiaMaxTokens.push(body.max_tokens);
        if (body.stream) {
          return new Response("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n", {
            status: 200,
            headers: { "content-type": "text/event-stream" }
          });
        }
        return new Response(
          JSON.stringify({
            choices: [{ message: { content: "ok" } }],
            usage: { prompt_tokens: 4, completion_tokens: 1 }
          }),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      return originalFetch(url, init);
    };

    const jwt = await createTestJwt(privateKey, {
      sub: "user-clamp-1",
      iss: "https://example.supabase.co/auth/v1",
      exp: Math.floor(Date.now() / 1000) + 3600
    });

    const callAi = (path: "/v1/ai/generate" | "/v1/ai/stream", id: string) =>
      handleRequest(
        new Request(`https://api.example${path}`, {
          method: "POST",
          headers: { authorization: `Bearer ${jwt}`, "content-type": "application/json" },
          body: JSON.stringify({
            request_id: id,
            feature: "chat",
            input: { text: "Hello" },
            limits: { max_output_tokens: 1024 }
          })
        }),
        env
      );

    const freeGen = await callAi("/v1/ai/generate", "req-clamp-free-1");
    assert.equal(freeGen.status, 200);
    const freeStream = await callAi("/v1/ai/stream", "req-clamp-free-2");
    assert.equal(freeStream.status, 200);
    assert.deepEqual(nvidiaMaxTokens, [512, 512]);

    planCode = "premium";
    const premGen = await callAi("/v1/ai/generate", "req-clamp-prem-1");
    assert.equal(premGen.status, 200);
    assert.deepEqual(nvidiaMaxTokens, [512, 512, 1024]);
  } finally {
    globalThis.fetch = originalFetch;
    restore();
  }
});

test("reserveUsage fails closed in production without Supabase secrets and is idempotent on request_id in memory", async () => {
  resetMemoryQuotaForTests();
  const prodNoSecrets: Env = {
    ENVIRONMENT: "production",
    AI_PROVIDER_MODE: "mock",
    GLOBAL_AI_ENABLED: "true",
    DAILY_USER_REQUEST_LIMIT: "10",
    GLOBAL_DAILY_REQUEST_LIMIT: "100"
  };
  const prodRes = await reserveUsage(prodNoSecrets, "u-prod", "req-prod-nosecret-1", "chat", 1);
  assert.equal(prodRes.allowed, false);

  resetMemoryQuotaForTests();
  const devEnv: Env = {
    ENVIRONMENT: "development",
    AI_PROVIDER_MODE: "mock",
    GLOBAL_AI_ENABLED: "true",
    DAILY_USER_REQUEST_LIMIT: "2",
    GLOBAL_DAILY_REQUEST_LIMIT: "10"
  };
  const r1 = await reserveUsage(devEnv, "u-dev", "same-req-id-1", "chat", 1);
  const r2 = await reserveUsage(devEnv, "u-dev", "same-req-id-1", "chat", 1);
  assert.equal(r1.allowed, true);
  assert.equal(r1.remainingToday, 1);
  assert.equal(r2.allowed, true);
  assert.equal(r2.remainingToday, 1);

  const r3 = await reserveUsage(devEnv, "u-dev", "distinct-req-id-2", "chat", 1);
  assert.equal(r3.allowed, true);
  assert.equal(r3.remainingToday, 0);

  const r4 = await reserveUsage(devEnv, "u-dev", "distinct-req-id-3", "chat", 1);
  assert.equal(r4.allowed, false);
  assert.equal(r4.errorCode, "QUOTA_EXCEEDED");
});

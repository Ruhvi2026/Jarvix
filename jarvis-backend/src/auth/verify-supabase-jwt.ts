import type { AuthenticatedUser, Env } from "../types.ts";

interface JwkKey extends JsonWebKey {
  kid?: string;
  alg?: string;
}

interface JwksCacheEntry {
  keys: JwkKey[];
  expiresAtMs: number;
}

let jwksCache: JwksCacheEntry | null = null;
const JWKS_TTL_MS = 10 * 60 * 1000;

function base64UrlToBytes(input: string): Uint8Array<ArrayBuffer> {
  const padded = input.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(input.length / 4) * 4, "=");
  const binary = atob(padded);
  const bytes = new Uint8Array(new ArrayBuffer(binary.length));
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function decodeJsonSegment<T>(segment: string): T | null {
  try {
    const bytes = base64UrlToBytes(segment);
    return JSON.parse(new TextDecoder().decode(bytes)) as T;
  } catch {
    return null;
  }
}

async function fetchJwksKeys(jwksUrl: string): Promise<JwkKey[]> {
  const now = Date.now();
  if (jwksCache && jwksCache.expiresAtMs > now) {
    return jwksCache.keys;
  }
  const resp = await fetch(jwksUrl, {
    headers: { accept: "application/json" }
  });
  if (!resp.ok) {
    throw new Error(`Failed to fetch JWKS (${resp.status})`);
  }
  const data = (await resp.json()) as { keys?: JwkKey[] };
  const keys = Array.isArray(data.keys) ? data.keys : [];
  jwksCache = { keys, expiresAtMs: now + JWKS_TTL_MS };
  return keys;
}

async function verifySignature(
  signingInput: string,
  signatureBytes: Uint8Array<ArrayBuffer>,
  jwk: JwkKey,
  alg: string
): Promise<boolean> {
  try {
    const encoder = new TextEncoder();
    const encoded = encoder.encode(signingInput);
    const data = new Uint8Array(new ArrayBuffer(encoded.byteLength));
    data.set(encoded);
    if (alg === "RS256") {
      const key = await crypto.subtle.importKey(
        "jwk",
        jwk,
        { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
        false,
        ["verify"]
      );
      return await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, signatureBytes, data);
    }
    if (alg === "ES256") {
      const key = await crypto.subtle.importKey(
        "jwk",
        jwk,
        { name: "ECDSA", namedCurve: "P-256" },
        false,
        ["verify"]
      );
      return await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, key, signatureBytes, data);
    }
    return false;
  } catch {
    return false;
  }
}

/**
 * Verifies a Supabase Bearer JWT using asymmetric JWKS signature verification,
 * issuer check, and expiration validation. Never trusts unverified claims.
 */
export async function verifySupabaseAuth(
  request: Request,
  env: Env
): Promise<{ ok: true; user: AuthenticatedUser } | { ok: false; message: string }> {
  const authHeader = request.headers.get("authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return { ok: false, message: "Missing Bearer authorization token." };
  }
  const token = authHeader.slice(7).trim();
  const parts = token.split(".");
  if (parts.length !== 3) {
    return { ok: false, message: "Malformed JWT." };
  }

  const header = decodeJsonSegment<{ alg?: string; kid?: string }>(parts[0]);
  const payload = decodeJsonSegment<{
    sub?: string;
    email?: string;
    iss?: string;
    exp?: number;
    nbf?: unknown;
    aud?: string | string[];
  }>(parts[1]);
  if (!header || !payload || !payload.sub || typeof payload.exp !== "number" || !Number.isFinite(payload.exp)) {
    return { ok: false, message: "Invalid JWT header or claims." };
  }

  const nowSec = Math.floor(Date.now() / 1000);
  if (payload.exp <= nowSec) {
    return { ok: false, message: "Access token expired." };
  }
  if (payload.nbf !== undefined) {
    if (typeof payload.nbf !== "number" || !Number.isFinite(payload.nbf)) {
      return { ok: false, message: "Invalid JWT claims." };
    }
    if (payload.nbf > nowSec) {
      return { ok: false, message: "Access token not yet valid." };
    }
  }

  const expectedIssuerPrefix = env.SUPABASE_URL
    ? `${env.SUPABASE_URL.replace(/\/$/, "")}/auth/v1`
    : undefined;
  if (
    expectedIssuerPrefix &&
    (typeof payload.iss !== "string" ||
      (payload.iss !== expectedIssuerPrefix && !payload.iss.startsWith(`${expectedIssuerPrefix}/`)))
  ) {
    return { ok: false, message: "Invalid token issuer." };
  }

  const jwksUrl =
    env.SUPABASE_JWKS_URL ??
    (env.SUPABASE_URL ? `${env.SUPABASE_URL.replace(/\/$/, "")}/auth/v1/.well-known/jwks.json` : "");
  if (!jwksUrl) {
    return { ok: false, message: "Server JWKS URL is not configured." };
  }

  const alg = header.alg ?? "";
  if (alg !== "RS256" && alg !== "ES256") {
    return { ok: false, message: `Unsupported JWT algorithm '${alg}'.` };
  }

  let keys: JwkKey[];
  try {
    keys = await fetchJwksKeys(jwksUrl);
  } catch {
    return { ok: false, message: "Unable to verify token signing keys." };
  }

  const candidate = header.kid
    ? keys.find((k) => k.kid === header.kid)
    : keys.find((k) => !k.alg || k.alg === alg);
  if (!candidate) {
    return { ok: false, message: "Signing key not found." };
  }

  let signatureBytes: Uint8Array<ArrayBuffer>;
  try {
    if (!parts[2]) {
      return { ok: false, message: "Invalid JWT signature." };
    }
    signatureBytes = base64UrlToBytes(parts[2]);
  } catch {
    return { ok: false, message: "Invalid JWT signature." };
  }

  let valid = false;
  try {
    valid = await verifySignature(`${parts[0]}.${parts[1]}`, signatureBytes, candidate, alg);
  } catch {
    return { ok: false, message: "Invalid JWT signature." };
  }
  if (!valid) {
    return { ok: false, message: "Invalid JWT signature." };
  }

  return {
    ok: true,
    user: {
      id: payload.sub,
      email: payload.email,
      role: "user",
      edition: "standard",
      plan: "free",
      tokenIssuer: payload.iss
    }
  };
}

export function resetJwksCacheForTests(): void {
  jwksCache = null;
}

export interface Env {
  ENVIRONMENT: string;
  AI_PROVIDER_MODE: string;
  GLOBAL_AI_ENABLED: string;
  SUPABASE_URL?: string;
  SUPABASE_JWKS_URL?: string;
  SUPABASE_SECRET_KEY?: string;
  NVIDIA_API_BASE_URL?: string;
  NVIDIA_API_KEY?: string;
  NVIDIA_MODEL?: string;
  MAX_REQUEST_BODY_BYTES?: string;
  MAX_OUTPUT_TOKENS_CEILING?: string;
  DAILY_USER_REQUEST_LIMIT?: string;
  GLOBAL_DAILY_REQUEST_LIMIT?: string;
  ALLOW_TEST_JWT?: string;
}

export type JarvisFeature =
  | "chat"
  | "agent_plan"
  | "agent_step"
  | "vision_step"
  | "research_compare";

export type JarvisEdition = "standard" | "power";

export interface AuthenticatedUser {
  id: string;
  email?: string;
  role: "user" | "admin";
  edition: JarvisEdition;
  plan: string;
  tokenIssuer?: string;
}

export interface ApiErrorPayload {
  request_id: string;
  status: "error";
  error_code:
    | "UNAUTHORIZED"
    | "FORBIDDEN"
    | "BAD_REQUEST"
    | "REQUEST_TOO_LARGE"
    | "RATE_LIMITED"
    | "QUOTA_EXCEEDED"
    | "GLOBAL_BUDGET_EXHAUSTED"
    | "AI_DISABLED"
    | "PROVIDER_UNAVAILABLE"
    | "NOT_FOUND"
    | "INTERNAL_ERROR";
  message: string;
}

export interface AiGenerateRequest {
  request_id: string;
  feature: JarvisFeature;
  task_id?: string;
  input: {
    text: string;
    system_instruction?: string;
    temperature?: number;
    images?: Array<{
      mime_type: string;
      base64_data: string;
      detail?: "low" | "high" | "auto";
    }>;
  };
  limits?: {
    max_output_tokens?: number;
  };
}

export interface ProviderGenerationResult {
  text: string;
  inputTokens: number;
  outputTokens: number;
  model: string;
  provider: string;
}

export interface UsageReservation {
  reservationId: string;
  requestId: string;
  userId: string;
  estimatedUnits: number;
  resetAtIso: string;
}

export function jsonResponse(body: unknown, status = 200, requestId?: string): Response {
  const headers: Record<string, string> = {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff"
  };
  if (requestId) headers["x-request-id"] = requestId;
  return new Response(JSON.stringify(body), { status, headers });
}

export function errorResponse(
  requestId: string,
  code: ApiErrorPayload["error_code"],
  message: string,
  status: number
): Response {
  const payload: ApiErrorPayload = {
    request_id: requestId,
    status: "error",
    error_code: code,
    message
  };
  return jsonResponse(payload, status, requestId);
}

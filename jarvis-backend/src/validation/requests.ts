import type { AiGenerateRequest, JarvisFeature } from "../types.ts";

const ALLOWED_FEATURES: ReadonlySet<string> = new Set<JarvisFeature>([
  "chat",
  "agent_plan",
  "agent_step",
  "vision_step",
  "research_compare"
]);

const MAX_PROMPT_CHARS = 32_000;
const MAX_SYSTEM_CHARS = 8_000;
const MAX_IMAGES = 2;
const MAX_IMAGE_BASE64_CHARS = 1_500_000;

export function validateAiGenerateRequest(
  raw: unknown,
  maxOutputTokensCeiling = 1024
): { ok: true; value: AiGenerateRequest } | { ok: false; message: string } {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    return { ok: false, message: "Request body must be a JSON object." };
  }
  const obj = raw as Record<string, unknown>;
  const requestId = typeof obj.request_id === "string" ? obj.request_id.trim() : "";
  if (requestId.length < 8 || requestId.length > 128) {
    return { ok: false, message: "request_id must be a string between 8 and 128 characters." };
  }
  const feature = typeof obj.feature === "string" ? obj.feature.trim() : "";
  if (!ALLOWED_FEATURES.has(feature)) {
    return { ok: false, message: `Unsupported feature '${feature}'.` };
  }
  if (!obj.input || typeof obj.input !== "object" || Array.isArray(obj.input)) {
    return { ok: false, message: "input object is required." };
  }
  const inputObj = obj.input as Record<string, unknown>;
  const text = typeof inputObj.text === "string" ? inputObj.text : "";
  if (!text.trim() || text.length > MAX_PROMPT_CHARS) {
    return { ok: false, message: `input.text must be non-empty and at most ${MAX_PROMPT_CHARS} chars.` };
  }
  const sysInst =
    typeof inputObj.system_instruction === "string" ? inputObj.system_instruction : undefined;
  if (sysInst && sysInst.length > MAX_SYSTEM_CHARS) {
    return { ok: false, message: `input.system_instruction exceeds ${MAX_SYSTEM_CHARS} chars.` };
  }
  const rawImages = Array.isArray(inputObj.images) ? inputObj.images : [];
  if (rawImages.length > MAX_IMAGES) {
    return { ok: false, message: `At most ${MAX_IMAGES} images are allowed per request.` };
  }
  const images: NonNullable<AiGenerateRequest["input"]["images"]> = [];
  for (const item of rawImages) {
    if (!item || typeof item !== "object") {
      return { ok: false, message: "Each image entry must be an object." };
    }
    const img = item as Record<string, unknown>;
    const mime = typeof img.mime_type === "string" ? img.mime_type : "";
    const b64 = typeof img.base64_data === "string" ? img.base64_data : "";
    if (!mime.startsWith("image/") || !b64 || b64.length > MAX_IMAGE_BASE64_CHARS) {
      return { ok: false, message: "Invalid image mime_type or base64 payload too large." };
    }
    const detail = img.detail === "high" || img.detail === "auto" ? img.detail : "low";
    images.push({ mime_type: mime, base64_data: b64, detail });
  }

  const rawLimits =
    obj.limits && typeof obj.limits === "object" ? (obj.limits as Record<string, unknown>) : {};
  const requestedMaxTokens =
    typeof rawLimits.max_output_tokens === "number" && Number.isFinite(rawLimits.max_output_tokens)
      ? Math.floor(rawLimits.max_output_tokens)
      : 512;
  const clampedMaxTokens = Math.max(16, Math.min(requestedMaxTokens, maxOutputTokensCeiling));

  const temp =
    typeof inputObj.temperature === "number" && Number.isFinite(inputObj.temperature)
      ? Math.max(0, Math.min(inputObj.temperature, 1.5))
      : undefined;

  return {
    ok: true,
    value: {
      request_id: requestId,
      feature: feature as JarvisFeature,
      task_id: typeof obj.task_id === "string" ? obj.task_id.slice(0, 128) : undefined,
      input: {
        text,
        system_instruction: sysInst,
        temperature: temp,
        images
      },
      limits: {
        max_output_tokens: clampedMaxTokens
      }
    }
  };
}

export function validateDeviceRegisterBody(
  raw: unknown
):
  | {
      ok: true;
      value: {
        device_id: string;
        app_version: string;
        edition: "standard" | "power";
        android_version: string;
      };
    }
  | { ok: false; message: string } {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    return { ok: false, message: "Request body must be a JSON object." };
  }
  const obj = raw as Record<string, unknown>;
  const deviceId = typeof obj.device_id === "string" ? obj.device_id.trim() : "";
  const appVersion = typeof obj.app_version === "string" ? obj.app_version.trim() : "";
  const edition = obj.edition === "power" ? "power" : obj.edition === "standard" ? "standard" : null;
  const androidVersion = typeof obj.android_version === "string" ? obj.android_version.trim() : "";

  if (deviceId.length < 8 || deviceId.length > 128) {
    return { ok: false, message: "device_id must be 8-128 characters." };
  }
  if (!appVersion || appVersion.length > 32) {
    return { ok: false, message: "app_version is required." };
  }
  if (!edition) {
    return { ok: false, message: "edition must be 'standard' or 'power'." };
  }
  if (!androidVersion || androidVersion.length > 32) {
    return { ok: false, message: "android_version is required." };
  }
  return {
    ok: true,
    value: {
      device_id: deviceId,
      app_version: appVersion,
      edition,
      android_version: androidVersion
    }
  };
}

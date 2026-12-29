import type { AiGenerateRequest, Env, ProviderGenerationResult } from "../../types.ts";
import type { AiProviderAdapter } from "../provider-interface.ts";

function buildMessages(req: AiGenerateRequest) {
  const messages: Array<Record<string, unknown>> = [];
  if (req.input.system_instruction?.trim()) {
    messages.push({ role: "system", content: req.input.system_instruction });
  }
  const images = req.input.images ?? [];
  if (images.length === 0) {
    messages.push({ role: "user", content: req.input.text });
  } else {
    const contentParts: Array<Record<string, unknown>> = [
      { type: "text", text: req.input.text }
    ];
    for (const img of images) {
      contentParts.push({
        type: "image_url",
        image_url: {
          url: `data:${img.mime_type};base64,${img.base64_data}`,
          detail: img.detail ?? "low"
        }
      });
    }
    messages.push({ role: "user", content: contentParts });
  }
  return messages;
}

/**
 * NVIDIA NIM OpenAI-compatible adapter.
 * Provider API key lives strictly in Worker secret binding `env.NVIDIA_API_KEY`.
 */
export const nvidiaProviderAdapter: AiProviderAdapter = {
  id: "nvidia",
  capabilities: {
    text: true,
    streaming: true,
    vision: false,
    structuredJson: true
  },

  async generate(req: AiGenerateRequest, env: Env): Promise<ProviderGenerationResult> {
    const apiKey = env.NVIDIA_API_KEY?.trim();
    if (!apiKey) {
      throw new Error("NVIDIA_API_KEY secret is not configured.");
    }
    const baseUrl = (env.NVIDIA_API_BASE_URL ?? "https://integrate.api.nvidia.com/v1").replace(/\/$/, "");
    const model = env.NVIDIA_MODEL?.trim() || "meta/llama-3.1-8b-instruct";

    const upstream = await fetch(`${baseUrl}/chat/completions`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        authorization: `Bearer ${apiKey}`
      },
      body: JSON.stringify({
        model,
        stream: false,
        temperature: req.input.temperature ?? 0.2,
        max_tokens: req.limits?.max_output_tokens ?? 512,
        messages: buildMessages(req)
      })
    });

    if (!upstream.ok) {
      throw new Error(`NVIDIA upstream returned HTTP ${upstream.status}`);
    }

    const data = (await upstream.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
      usage?: { prompt_tokens?: number; completion_tokens?: number };
    };
    const text = data.choices?.[0]?.message?.content?.trim() ?? "";
    return {
      text,
      inputTokens: data.usage?.prompt_tokens ?? Math.ceil(req.input.text.length / 4),
      outputTokens: data.usage?.completion_tokens ?? Math.ceil(text.length / 4),
      model,
      provider: "nvidia"
    };
  },

  async stream(req: AiGenerateRequest, env: Env): Promise<Response> {
    const apiKey = env.NVIDIA_API_KEY?.trim();
    if (!apiKey) {
      throw new Error("NVIDIA_API_KEY secret is not configured.");
    }
    const baseUrl = (env.NVIDIA_API_BASE_URL ?? "https://integrate.api.nvidia.com/v1").replace(/\/$/, "");
    const model = env.NVIDIA_MODEL?.trim() || "meta/llama-3.1-8b-instruct";

    const upstream = await fetch(`${baseUrl}/chat/completions`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        authorization: `Bearer ${apiKey}`
      },
      body: JSON.stringify({
        model,
        stream: true,
        temperature: req.input.temperature ?? 0.2,
        max_tokens: req.limits?.max_output_tokens ?? 512,
        messages: buildMessages(req)
      })
    });

    if (!upstream.ok || !upstream.body) {
      throw new Error(`NVIDIA stream returned HTTP ${upstream.status}`);
    }

    // Stream directly to client without buffering in Worker memory (respects 128 MB free limit)
    return new Response(upstream.body, {
      status: 200,
      headers: {
        "content-type": "text/event-stream; charset=utf-8",
        "cache-control": "no-store",
        "x-request-id": req.request_id
      }
    });
  }
};

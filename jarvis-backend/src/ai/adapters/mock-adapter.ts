import type { AiGenerateRequest, Env, ProviderGenerationResult } from "../../types.ts";
import type { AiProviderAdapter } from "../provider-interface.ts";

export const mockProviderAdapter: AiProviderAdapter = {
  id: "mock",
  capabilities: {
    text: true,
    streaming: true,
    vision: true,
    structuredJson: true
  },

  async generate(req: AiGenerateRequest, _env: Env): Promise<ProviderGenerationResult> {
    const reply =
      req.feature === "agent_plan"
        ? JSON.stringify({ tool: "chat" })
        : `Jarvis mock reply (${req.feature}): received "${req.input.text.slice(0, 80)}"`;
    return {
      text: reply,
      inputTokens: Math.ceil(req.input.text.length / 4),
      outputTokens: Math.ceil(reply.length / 4),
      model: "jarvis-mock-v1",
      provider: "mock"
    };
  },

  async stream(req: AiGenerateRequest, env: Env): Promise<Response> {
    const result = await this.generate(req, env);
    const encoder = new TextEncoder();
    const body = new ReadableStream({
      start(controller) {
        const chunk = {
          choices: [{ delta: { content: result.text } }]
        };
        controller.enqueue(encoder.encode(`data: ${JSON.stringify(chunk)}\n\n`));
        controller.enqueue(encoder.encode("data: [DONE]\n\n"));
        controller.close();
      }
    });
    return new Response(body, {
      status: 200,
      headers: {
        "content-type": "text/event-stream; charset=utf-8",
        "cache-control": "no-store",
        "x-request-id": req.request_id
      }
    });
  }
};

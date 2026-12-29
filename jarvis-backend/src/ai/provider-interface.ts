import type { AiGenerateRequest, Env, ProviderGenerationResult } from "../types.ts";

export interface ProviderCapabilities {
  text: boolean;
  streaming: boolean;
  vision: boolean;
  structuredJson: boolean;
}

export interface AiProviderAdapter {
  readonly id: string;
  readonly capabilities: ProviderCapabilities;
  generate(req: AiGenerateRequest, env: Env): Promise<ProviderGenerationResult>;
  stream(req: AiGenerateRequest, env: Env): Promise<Response>;
}

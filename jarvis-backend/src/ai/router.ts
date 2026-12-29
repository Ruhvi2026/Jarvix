import type { Env } from "../types.ts";
import { mockProviderAdapter } from "./adapters/mock-adapter.ts";
import { nvidiaProviderAdapter } from "./adapters/nvidia-adapter.ts";
import type { AiProviderAdapter } from "./provider-interface.ts";

export function selectProviderAdapter(env: Env): AiProviderAdapter {
  const mode = (env.AI_PROVIDER_MODE ?? "mock").trim().toLowerCase();
  if (mode === "nvidia" && env.NVIDIA_API_KEY) {
    return nvidiaProviderAdapter;
  }
  return mockProviderAdapter;
}

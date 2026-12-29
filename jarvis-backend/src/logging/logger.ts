export interface LogFields {
  requestId: string;
  event: string;
  userId?: string;
  feature?: string;
  status?: number;
  latencyMs?: number;
  errorCode?: string;
  provider?: string;
}

/**
 * Audit-safe logger: never logs raw prompts, access tokens, provider keys, or screen contents.
 */
export function logEvent(fields: LogFields): void {
  const safe = {
    ts: new Date().toISOString(),
    request_id: fields.requestId,
    event: fields.event,
    ...(fields.userId ? { user_id: fields.userId } : {}),
    ...(fields.feature ? { feature: fields.feature } : {}),
    ...(fields.status !== undefined ? { status: fields.status } : {}),
    ...(fields.latencyMs !== undefined ? { latency_ms: fields.latencyMs } : {}),
    ...(fields.errorCode ? { error_code: fields.errorCode } : {}),
    ...(fields.provider ? { provider: fields.provider } : {})
  };
  console.log(JSON.stringify(safe));
}

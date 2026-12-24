// Pure, dependency-free logic for the opencode-usage Edge Function.
// Runs unchanged on Deno (Supabase Edge) and Node 22/24 (unit tests).

export type UsageSource = "chatbox" | "workspace" | "agents";

export interface UsageRow {
  user_id: string;
  requests_used: number;
  daily_requests_used: number;
  tokens_input: number;
  tokens_output: number;
  daily_limit: number;
  monthly_limit: number;
  daily_reset_at: string;
  monthly_reset_at: string;
}

export interface UsageActionPayload {
  action: "status" | "reserve" | "record";
  request_id?: string;
  source?: UsageSource;
  model_id?: string;
  tokens_input?: number;
  tokens_output?: number;
}

export class UsageError extends Error {
  code: string;
  status: number;
  constructor(code: string, status = 400) {
    super(code);
    this.code = code;
    this.status = status;
  }
}

export function normalizeSource(raw: unknown): UsageSource {
  if (raw === "workspace" || raw === "agents" || raw === "chatbox") return raw;
  return "chatbox";
}

export function sanitizeTokenCount(raw: unknown): number {
  const n = typeof raw === "number" ? raw : Number(raw);
  if (!Number.isFinite(n) || n < 0) return 0;
  return Math.min(10_000_000, Math.floor(n));
}

export function validateRequestId(raw: unknown): string {
  if (typeof raw !== "string") throw new UsageError("invalid_request_id", 400);
  const clean = raw.trim();
  if (clean.length < 4 || clean.length > 128 || !/^[A-Za-z0-9._:-]+$/.test(clean)) {
    throw new UsageError("invalid_request_id", 400);
  }
  return clean;
}

export function parseUsageAction(body: unknown): UsageActionPayload {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    throw new UsageError("invalid_body", 400);
  }
  const obj = body as Record<string, unknown>;
  const action = obj.action;
  if (action === "status") return { action: "status" };
  if (action === "reserve" || action === "record") {
    const modelRaw = typeof obj.model_id === "string" ? obj.model_id.trim().slice(0, 160) : "";
    return {
      action,
      request_id: validateRequestId(obj.request_id),
      source: normalizeSource(obj.source),
      model_id: modelRaw,
      tokens_input: sanitizeTokenCount(obj.tokens_input),
      tokens_output: sanitizeTokenCount(obj.tokens_output),
    };
  }
  throw new UsageError("invalid_action", 400);
}

export function buildUsageSnapshot(row: UsageRow, nowMs = Date.now()) {
  const dailyExpired = Date.parse(row.daily_reset_at) <= nowMs;
  const monthlyExpired = Date.parse(row.monthly_reset_at) <= nowMs;
  const dailyUsed = monthlyExpired || dailyExpired ? 0 : Math.max(0, Number(row.daily_requests_used) || 0);
  const monthlyUsed = monthlyExpired ? 0 : Math.max(0, Number(row.requests_used) || 0);
  const tokensIn = monthlyExpired ? 0 : Math.max(0, Number(row.tokens_input) || 0);
  const tokensOut = monthlyExpired ? 0 : Math.max(0, Number(row.tokens_output) || 0);
  const dailyLimit = Math.max(0, Number(row.daily_limit) || 0);
  const monthlyLimit = Math.max(0, Number(row.monthly_limit) || 0);

  return {
    user_id: row.user_id,
    requests_used: monthlyUsed,
    daily_requests_used: dailyUsed,
    tokens_input: tokensIn,
    tokens_output: tokensOut,
    daily_limit: dailyLimit,
    monthly_limit: monthlyLimit,
    remaining_daily: Math.max(0, dailyLimit - dailyUsed),
    remaining_monthly: Math.max(0, monthlyLimit - monthlyUsed),
    daily_reset_at: row.daily_reset_at,
    monthly_reset_at: row.monthly_reset_at,
  };
}

export function extractBearerToken(authHeader: string | null): string | null {
  if (!authHeader) return null;
  const match = authHeader.match(/^Bearer\s+(.+)$/i);
  const token = match?.[1]?.trim();
  return token && token.length >= 16 ? token : null;
}

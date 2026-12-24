// Edge Function: opencode-usage
// Enforces independent per-user usage limits and idempotent request accounting
// using the authenticated caller's Supabase JWT (never trusts client-supplied user_id or counters).
import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2.45.4";
import {
  buildUsageSnapshot,
  extractBearerToken,
  parseUsageAction,
  UsageError,
  type UsageRow,
} from "./logic.ts";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });
}

function adminClient(): SupabaseClient {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new UsageError("server_not_configured", 500);
  return createClient(url, key, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json(405, { ok: false, error: "method_not_allowed" });

  try {
    const token = extractBearerToken(req.headers.get("authorization"));
    if (!token) return json(401, { ok: false, error: "missing_auth" });

    const admin = adminClient();
    const { data: authData, error: authError } = await admin.auth.getUser(token);
    if (authError || !authData.user) {
      return json(401, { ok: false, error: "invalid_auth" });
    }
    const userId = authData.user.id;

    let rawBody: unknown;
    try {
      rawBody = await req.json();
    } catch {
      return json(400, { ok: false, error: "invalid_json" });
    }
    const payload = parseUsageAction(rawBody);

    if (payload.action === "status") {
      const { data, error } = await admin.rpc("usage_init_user", { p_user_id: userId });
      if (error || !data) return json(500, { ok: false, error: "usage_init_failed" });
      return json(200, { ok: true, usage: buildUsageSnapshot(data as UsageRow) });
    }

    const { data, error } = await admin.rpc("usage_record_request", {
      p_user_id: userId,
      p_request_id: payload.request_id!,
      p_source: payload.source ?? "chatbox",
      p_model_id: payload.model_id ?? "",
      p_tokens_in: payload.tokens_input ?? 0,
      p_tokens_out: payload.tokens_output ?? 0,
      p_enforce_limit: payload.action === "reserve",
    });
    if (error || !data) return json(500, { ok: false, error: "usage_record_failed" });

    const result = data as Record<string, unknown>;
    const allowed = result.allowed !== false;
    return json(allowed ? 200 : 429, {
      ok: allowed,
      allowed,
      duplicate: Boolean(result.duplicate),
      reason: result.reason ?? null,
      usage: { ...result, user_id: userId },
    });
  } catch (err) {
    if (err instanceof UsageError) {
      return json(err.status, { ok: false, error: err.code });
    }
    return json(500, { ok: false, error: "internal_error" });
  }
});

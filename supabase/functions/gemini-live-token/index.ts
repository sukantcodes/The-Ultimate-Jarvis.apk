// Short-lived Gemini Live ephemeral token minter.
// Never exposes the long-lived GEMINI_API_KEY to Android APKs, logs, or UI responses.
// Requires authenticated Supabase user JWT + server-side GEMINI_API_KEY secret.

import { adminClient, authenticate, json, sanitizeText } from "../jcie-api/common.ts";

const ALLOWED_MODELS = new Set([
  "models/gemini-3.1-flash-live-preview",
  "models/gemini-3.8-live",
  "models/gemini-live-1",
]);

const DEFAULT_MODEL = "models/gemini-3.1-flash-live-preview";
const AUTH_TOKENS_URL = "https://generativelanguage.googleapis.com/v1beta/auth_tokens";

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const user = await authenticate(req, admin);
    if (!user) return json({ error: "unauthorized" }, 401);

    const { data: allowed } = await admin.rpc("jcie_rate_check", {
      p_bucket: `gemini_live_token:${user.id}`,
      p_limit: 20,
      p_window_seconds: 300,
    });
    if (allowed === false) {
      return json({ error: "rate_limited", message: "Too many live session token requests." }, 429);
    }

    const apiKey = Deno.env.get("GEMINI_API_KEY")?.trim();
    if (!apiKey) {
      return json(
        {
          error: "gemini_not_configured",
          configured: false,
          message: "Server-side GEMINI_API_KEY secret is not configured.",
        },
        503,
      );
    }

    let body: Record<string, unknown> = {};
    try {
      body = (await req.json()) as Record<string, unknown>;
    } catch {
      body = {};
    }

    const requestedModel = sanitizeText(body.model, 80);
    const model = ALLOWED_MODELS.has(requestedModel) ? requestedModel : DEFAULT_MODEL;

    // 10-minute session lifetime, 2-minute window to initiate the WebSocket handshake.
    const now = Date.now();
    const expireTime = new Date(now + 10 * 60 * 1000).toISOString();
    const newSessionExpireTime = new Date(now + 2 * 60 * 1000).toISOString();

    const upstreamResp = await fetch(AUTH_TOKENS_URL, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": apiKey,
      },
      body: JSON.stringify({
        uses: 1,
        expireTime,
        newSessionExpireTime,
        bidiGenerateContentSetup: {
          model,
        },
      }),
    });

    if (!upstreamResp.ok) {
      await admin.from("jcie_audit_logs").insert({
        user_id: user.id,
        actor_type: "system",
        action: "gemini_live_token_issue",
        outcome: "error",
        severity: "error",
        summary: `Upstream Gemini token endpoint returned HTTP ${upstreamResp.status}`,
        details: { status: upstreamResp.status, model },
      });
      return json(
        { error: "upstream_error", message: `Token minting failed (HTTP ${upstreamResp.status}).` },
        502,
      );
    }

    const payload = (await upstreamResp.json()) as { name?: string; expireTime?: string };
    if (!payload.name) {
      return json({ error: "upstream_invalid", message: "No ephemeral token returned." }, 502);
    }

    await admin.from("jcie_audit_logs").insert({
      user_id: user.id,
      actor_type: "user",
      action: "gemini_live_token_issue",
      outcome: "ok",
      severity: "info",
      summary: "Issued short-lived Gemini Live ephemeral token",
      details: { model, expires_at: payload.expireTime ?? expireTime },
    });

    return json({
      token: payload.name,
      model,
      expires_at: payload.expireTime ?? expireTime,
      new_session_expires_at: newSessionExpireTime,
      auth_header: "Authorization",
      ws_url:
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained",
    });
  } catch (_err) {
    return json({ error: "server_error" }, 500);
  }
});

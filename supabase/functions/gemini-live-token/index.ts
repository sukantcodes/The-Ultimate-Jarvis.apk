// Short-lived Gemini Live ephemeral token minter.
// Never exposes the long-lived GEMINI_API_KEY to Android APKs, logs, or UI responses.
// Follows Google AI Studio Live API docs: POST /v1beta/auth_tokens -> BidiGenerateContentConstrained
// authenticated via `Authorization: Token <ephemeral>` or `?access_token=<ephemeral>`.

import { adminClient, authenticate, isAccessBlocked, json, sanitizeText } from "./common.ts";

const ALLOWED_MODELS = new Set([
  "models/gemini-3.1-flash-live-preview",
  "models/gemini-3.8-live",
  "models/gemini-live-1",
  "models/gemini-4-live",
]);

const DEFAULT_MODEL = "models/gemini-live-1";
const AUTH_TOKENS_URL = "https://generativelanguage.googleapis.com/v1beta/auth_tokens";
const WS_CONSTRAINED_URL =
  "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained";

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ ok: false, error: "method_not_allowed", message: "POST required." }, 405);

  try {
    const admin = adminClient();
    const user = await authenticate(req, admin);
    if (!user) return json({ ok: false, error: "unauthorized", message: "Valid account session required." }, 401);

    if (await isAccessBlocked(admin, user.id, req)) {
      return json({ ok: false, error: "access_blocked", message: "Access is restricted for this account." }, 403);
    }

    const { data: allowed, error: rateErr } = await admin.rpc("jcie_rate_check", {
      p_bucket: `gemini_live_token:${user.id}`,
      p_limit: 20,
      p_window_seconds: 300,
    });
    if (rateErr || allowed !== true) {
      return json({ ok: false, error: "rate_limited", message: "Too many live session token requests." }, 429);
    }

    const apiKey = Deno.env.get("GEMINI_API_KEY")?.trim();
    if (!apiKey) {
      return json(
        {
          ok: false,
          error: "gemini_not_configured",
          configured: false,
          message: "Server-side GEMINI_API_KEY secret is not configured.",
        },
        503,
      );
    }

    let body: Record<string, unknown> = {};
    try {
      const parsed = await req.json();
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
        body = parsed as Record<string, unknown>;
      }
    } catch {
      body = {};
    }

    const requestedModel = sanitizeText(body.model, 80);
    const model = ALLOWED_MODELS.has(requestedModel) ? requestedModel : DEFAULT_MODEL;

    // 15-minute session window (with sessionResumption enabled for reconnects),
    // 2-minute window to initiate the initial WebSocket handshake.
    const now = Date.now();
    const expireTime = new Date(now + 15 * 60 * 1000).toISOString();
    const newSessionExpireTime = new Date(now + 2 * 60 * 1000).toISOString();

    const upstreamResp = await fetch(AUTH_TOKENS_URL, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": apiKey,
      },
      signal: AbortSignal.timeout(10_000),
      body: JSON.stringify({
        uses: 1,
        expireTime,
        newSessionExpireTime,
        bidiGenerateContentSetup: {
          model,
          sessionResumption: {},
          generationConfig: {
            responseModalities: ["AUDIO"],
          },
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
        { ok: false, error: "upstream_error", message: `Token minting failed (HTTP ${upstreamResp.status}).` },
        502,
      );
    }

    const payload = (await upstreamResp.json()) as { name?: string; expireTime?: string };
    if (!payload.name) {
      return json({ ok: false, error: "upstream_invalid", message: "No ephemeral token returned." }, 502);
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
      ok: true,
      token: payload.name,
      model,
      expires_at: payload.expireTime ?? expireTime,
      new_session_expires_at: newSessionExpireTime,
      auth_header: "Authorization",
      auth_scheme: "Token",
      ws_url: WS_CONSTRAINED_URL,
    });
  } catch (_err) {
    return json({ ok: false, error: "server_error", message: "Internal error minting live token." }, 500);
  }
});

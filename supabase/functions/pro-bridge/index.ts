// Edge Function: pro-bridge
// Authenticated gateway between the JARVIS Android app (Supabase Auth JWT)
// and the Neon-backed website billing & activation-key API (/api/bridge).
import { createClient } from "npm:@supabase/supabase-js@2.45.4";
import { buildBridgePayload, extractBearer, isPermanentOwner } from "./logic.ts";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

async function hmacSha256Hex(secret: string, message: string): Promise<string> {
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("HMAC", key, enc.encode(message));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json(405, { ok: false, error: "method_not_allowed" });

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const neonBridgeUrl = Deno.env.get("NEON_BRIDGE_URL")?.trim();
  const bridgeSecret = Deno.env.get("BRIDGE_HMAC_SECRET")?.trim();

  if (!supabaseUrl || !serviceKey) return json(503, { ok: false, error: "server_not_configured" });

  let rawBody: Record<string, unknown>;
  try {
    rawBody = (await req.json()) as Record<string, unknown>;
  } catch {
    return json(400, { ok: false, error: "invalid_json" });
  }

  const admin = createClient(supabaseUrl, serviceKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  // Public plan catalog does not require signing in (Guest Mode friendly).
  if (rawBody.action === "plans") {
    if (neonBridgeUrl && bridgeSecret) {
      const payload = JSON.stringify({ action: "plans" });
      const ts = String(Math.floor(Date.now() / 1000));
      const sig = await hmacSha256Hex(bridgeSecret, `${ts}.${payload}`);
      try {
        const res = await fetch(neonBridgeUrl, {
          method: "POST",
          headers: { "Content-Type": "application/json", "x-jarvis-timestamp": ts, "x-jarvis-signature": sig },
          body: payload,
        });
        const data = (await res.json()) as Record<string, unknown>;
        return json(res.status, data);
      } catch {
        return json(502, { ok: false, error: "neon_bridge_unreachable" });
      }
    }
    return json(503, { ok: false, error: "billing_backend_not_configured" });
  }

  const token = extractBearer(req.headers.get("authorization"));
  if (!token) return json(401, { ok: false, error: "missing_auth" });

  const { data: authData, error: authErr } = await admin.auth.getUser(token);
  if (authErr || !authData.user) return json(401, { ok: false, error: "invalid_auth" });

  const user = authData.user;
  const email = (user.email ?? "").trim().toLowerCase();
  const displayName =
    String(user.user_metadata?.full_name ?? user.user_metadata?.name ?? email.split("@")[0] ?? "JARVIS Operator");
  const emailVerified = Boolean(user.email_confirmed_at || user.confirmed_at);

  const built = buildBridgePayload(rawBody, { id: user.id, email, displayName, emailVerified });
  if (!built.ok) return json(400, { ok: false, error: built.error });

  const ownerPermanent = isPermanentOwner(
    user.id,
    email,
    Deno.env.get("OWNER_PERMANENT_PRO_EMAILS"),
    Deno.env.get("OWNER_PERMANENT_PRO_USER_IDS")
  );

  // Forward to authoritative Neon backend when configured.
  if (neonBridgeUrl && bridgeSecret) {
    const bodyStr = JSON.stringify(built.payload);
    const ts = String(Math.floor(Date.now() / 1000));
    const sig = await hmacSha256Hex(bridgeSecret, `${ts}.${bodyStr}`);
    try {
      const res = await fetch(neonBridgeUrl, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-jarvis-timestamp": ts,
          "x-jarvis-signature": sig,
        },
        body: bodyStr,
      });
      const data = (await res.json()) as Record<string, unknown>;
      return json(res.status, data);
    } catch {
      if (built.payload.action !== "status") {
        return json(502, { ok: false, error: "neon_bridge_unreachable", message: "Subscription server temporarily unreachable." });
      }
    }
  }

  // Honest fallback for `status` using the Supabase mirror or Permanent Owner allowlist.
  if (built.payload.action === "status") {
    const { data: mirror } = await admin
      .from("user_entitlements")
      .select("*")
      .eq("user_id", user.id)
      .maybeSingle();

    const isPro = ownerPermanent || (mirror?.plan_code === "pro" && mirror?.is_permanent) ||
      (mirror?.plan_code === "pro" && mirror?.current_period_end && Date.parse(mirror.current_period_end) > Date.now());

    return json(200, {
      ok: true,
      degraded: !neonBridgeUrl,
      entitlement: {
        userId: user.id,
        email,
        planCode: isPro ? "pro" : "free",
        effectiveTier: isPro ? "pro" : "free",
        status: ownerPermanent ? "active" : mirror?.status ?? "active",
        source: ownerPermanent ? "owner_permanent" : mirror?.source ?? "free",
        isPermanent: ownerPermanent || Boolean(mirror?.is_permanent),
        isFounder: ownerPermanent || Boolean(mirror?.is_founder),
        isProActive: Boolean(isPro),
        trialEligible: !isPro && !ownerPermanent && Boolean(neonBridgeUrl),
        currentPeriodEnd: ownerPermanent ? null : mirror?.current_period_end ?? null,
        dailyQuota: isPro ? Number(mirror?.daily_quota ?? 1000) : Number(mirror?.daily_quota ?? 100),
        monthlyQuota: isPro ? Number(mirror?.monthly_quota ?? 10000) : Number(mirror?.monthly_quota ?? 500),
        maxSchedules: isPro ? 9999 : 3,
        maxConnectors: isPro ? 9999 : 5,
        maxDevices: isPro ? 5 : 1,
        version: Number(mirror?.version ?? 1),
        serverTimeIso: new Date().toISOString(),
        graceHours: 72,
      },
      orders: [],
      redemptions: [],
      devices: [],
    });
  }

  return json(503, {
    ok: false,
    error: "billing_backend_not_configured",
    message: "Set NEON_BRIDGE_URL and BRIDGE_HMAC_SECRET in Supabase Edge Function secrets to enable Pro activations.",
  });
});

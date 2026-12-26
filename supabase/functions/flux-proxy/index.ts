import { createClient } from "https://esm.sh/@supabase/supabase-js@2.45.4";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-flux-user-token, x-flux-account-id",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(status: number, body: Record<string, unknown>) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
  if (req.method !== "POST") return json(405, { ok: false, error: "Method not allowed" });

  // Always authenticate the caller. Missing server auth config must fail closed, never open the proxy.
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY") ?? "";
  const authHeader = req.headers.get("authorization") ?? "";
  if (!supabaseUrl || !anonKey) {
    return json(503, { ok: false, error: "Server auth configuration is missing." });
  }
  if (!authHeader.startsWith("Bearer ")) {
    return json(401, { ok: false, error: "Missing Supabase authentication token." });
  }
  const client = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: authHeader } },
  });
  const { data, error } = await client.auth.getUser();
  if (error || !data?.user) {
    return json(401, { ok: false, error: "Unauthorized session." });
  }

  const cfAccountId = (Deno.env.get("CLOUDFLARE_ACCOUNT_ID") ?? req.headers.get("x-flux-account-id") ?? "").trim();
  const cfToken = (Deno.env.get("CLOUDFLARE_API_TOKEN") ?? req.headers.get("x-flux-user-token") ?? "").trim();
  if (!cfAccountId || !cfToken) {
    return json(500, {
      ok: false,
      error: "Backend Cloudflare FLUX secrets (CLOUDFLARE_ACCOUNT_ID / CLOUDFLARE_API_TOKEN) are not configured on this Edge Function.",
    });
  }

  let payload: Record<string, unknown>;
  try {
    payload = await req.json();
  } catch {
    return json(400, { ok: false, error: "Expected JSON body." });
  }

  const action = String(payload.action ?? "generate");
  const modelId = String(payload.modelId ?? "@cf/black-forest-labs/flux-1-schnell").replace(/^\/+/, "");

  if (action === "health") {
    const verifyRes = await fetch(`https://api.cloudflare.com/client/v4/accounts/${cfAccountId}/tokens/verify`, {
      headers: { Authorization: `Bearer ${cfToken}` },
    });
    if (!verifyRes.ok) {
      const txt = await verifyRes.text().catch(() => "");
      return json(verifyRes.status, { ok: false, error: txt.slice(0, 260) || "Cloudflare token check failed." });
    }
    return json(200, { ok: true, success: true, modelId });
  }

  const prompt = String(payload.prompt ?? "").trim();
  if (!prompt) return json(400, { ok: false, error: "prompt is required" });

  const cfUrl = `https://api.cloudflare.com/client/v4/accounts/${cfAccountId}/ai/run/${modelId}`;
  const isFlux2 = modelId.toLowerCase().includes("flux-2");

  let cfRes: Response;
  if (!isFlux2) {
    const steps = Math.max(1, Math.min(8, Number(payload.steps ?? 4)));
    const bodyObj: Record<string, unknown> = { prompt: prompt.slice(0, 2048), steps };
    if (payload.seed !== undefined && payload.seed !== null) bodyObj.seed = Number(payload.seed);
    cfRes = await fetch(cfUrl, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${cfToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(bodyObj),
    });
  } else {
    const form = new FormData();
    form.append("prompt", prompt.slice(0, 2048));
    if (payload.width) form.append("width", String(payload.width));
    if (payload.height) form.append("height", String(payload.height));
    if (!modelId.toLowerCase().includes("klein") && payload.steps) {
      form.append("steps", String(Math.max(1, Math.min(50, Number(payload.steps)))));
    }
    if (payload.seed !== undefined && payload.seed !== null) form.append("seed", String(payload.seed));
    const refs = Array.isArray(payload.referenceImages) ? payload.referenceImages : [];
    refs.slice(0, 4).forEach((item: unknown, idx: number) => {
      const rec = item as Record<string, unknown>;
      const b64 = String(rec?.base64 ?? "");
      const mime = String(rec?.mimeType ?? "image/jpeg");
      if (b64) {
        const bin = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
        form.append(`input_image_${idx}`, new Blob([bin], { type: mime }), `ref_${idx}.jpg`);
      }
    });
    cfRes = await fetch(cfUrl, {
      method: "POST",
      headers: { Authorization: `Bearer ${cfToken}` },
      body: form,
    });
  }

  const contentType = cfRes.headers.get("content-type") ?? "application/json";
  if (contentType.startsWith("image/")) {
    const buf = await cfRes.arrayBuffer();
    const bytes = new Uint8Array(buf);
    let binary = "";
    const chunk = 0x8000;
    for (let i = 0; i < bytes.length; i += chunk) {
      binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
    }
    return json(cfRes.status, { success: cfRes.ok, result: { image: btoa(binary) } });
  }

  const text = await cfRes.text();
  return new Response(text, {
    status: cfRes.status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });
});

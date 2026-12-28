// Official Meta WhatsApp Business Cloud API webhook receiver.
// - GET: responds to hub.challenge verification using SHA-256 hash comparison.
// - POST: validates X-Hub-Signature-256 (HMAC-SHA256 with WHATSAPP_APP_SECRET),
//         maps phone_number_id to the owning jcie_connectors row, and enqueues
//         deduplicated metadata events into jcie_events for the persistent worker.

import {
  adminClient,
  hmacSha256Hex,
  json,
  sanitizeText,
  sha256Hex,
  timingSafeEqual,
} from "../jcie-api/common.ts";

interface WhatsAppWebhookPayload {
  object?: string;
  entry?: Array<{
    id?: string;
    changes?: Array<{
      field?: string;
      value?: {
        messaging_product?: string;
        metadata?: {
          phone_number_id?: string;
          display_phone_number?: string;
        };
        contacts?: Array<{
          wa_id?: string;
          profile?: { name?: string };
        }>;
        messages?: Array<{
          id?: string;
          from?: string;
          timestamp?: string;
          type?: string;
          text?: { body?: string };
        }>;
        statuses?: Array<{
          id?: string;
          recipient_id?: string;
          status?: string;
          timestamp?: string;
        }>;
      };
    }>;
  }>;
}

Deno.serve(async (req: Request) => {
  const admin = adminClient();

  if (req.method === "GET") {
    const url = new URL(req.url);
    const mode = url.searchParams.get("hub.mode");
    const token = url.searchParams.get("hub.verify_token") ?? "";
    const challenge = url.searchParams.get("hub.challenge") ?? "";
    if (mode !== "subscribe" || !token || !challenge) {
      return json({ error: "bad_request" }, 400);
    }

    const expectedGlobal = Deno.env.get("WHATSAPP_WEBHOOK_VERIFY_TOKEN")?.trim();
    if (expectedGlobal && timingSafeEqual(token, expectedGlobal)) {
      return new Response(challenge, { status: 200, headers: { "Content-Type": "text/plain" } });
    }

    const tokenHash = await sha256Hex(token);
    const { data: connector } = await admin
      .from("jcie_connectors")
      .select("id")
      .eq("provider_type", "whatsapp_cloud_api")
      .eq("webhook_verify_hash", tokenHash)
      .maybeSingle();

    if (!connector) return json({ error: "forbidden" }, 403);
    return new Response(challenge, { status: 200, headers: { "Content-Type": "text/plain" } });
  }

  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  const rawBody = await req.text();
  if (rawBody.length === 0 || rawBody.length > 512_000) {
    return json({ error: "invalid_payload_size" }, 400);
  }

  const appSecret = Deno.env.get("WHATSAPP_APP_SECRET")?.trim();
  if (!appSecret) {
    return json({ error: "webhook_secret_not_configured" }, 503);
  }

  const sigHeader = req.headers.get("x-hub-signature-256") ?? "";
  if (!sigHeader.startsWith("sha256=")) {
    return json({ error: "missing_signature" }, 401);
  }
  const expectedSig = `sha256=${await hmacSha256Hex(appSecret, rawBody)}`;
  if (!timingSafeEqual(sigHeader.toLowerCase(), expectedSig.toLowerCase())) {
    return json({ error: "invalid_signature" }, 401);
  }

  let payload: WhatsAppWebhookPayload;
  try {
    payload = JSON.parse(rawBody) as WhatsAppWebhookPayload;
  } catch {
    return json({ error: "invalid_json" }, 400);
  }

  if (payload.object !== "whatsapp_business_account" || !Array.isArray(payload.entry)) {
    return json({ ok: true, ignored: true });
  }

  let enqueued = 0;
  let deduplicated = 0;

  for (const entry of payload.entry) {
    for (const change of entry.changes ?? []) {
      const value = change.value;
      const phoneNumberId = sanitizeText(value?.metadata?.phone_number_id, 64);
      if (!phoneNumberId) continue;

      const { data: connector } = await admin
        .from("jcie_connectors")
        .select("id, user_id, status")
        .eq("provider_type", "whatsapp_cloud_api")
        .eq("account_identifier", phoneNumberId)
        .neq("status", "revoked")
        .maybeSingle();

      if (!connector) continue;

      const contactNames = new Map<string, string>();
      for (const c of value?.contacts ?? []) {
        if (c.wa_id) contactNames.set(c.wa_id, sanitizeText(c.profile?.name, 80));
      }

      for (const msg of value?.messages ?? []) {
        const msgId = sanitizeText(msg.id, 128);
        const fromId = sanitizeText(msg.from, 64);
        if (!msgId || !fromId) continue;

        const bodyText = sanitizeText(msg.text?.body, 2000);
        const { data: res } = await admin.rpc("jcie_enqueue_event", {
          p_user_id: connector.user_id,
          p_connector_id: connector.id,
          p_channel: "whatsapp",
          p_direction: "inbound",
          p_external_event_id: msgId,
          p_conversation_id: fromId,
          p_contact_id: fromId,
          p_event_type: sanitizeText(msg.type, 32) || "text",
          p_sender_is_self: false,
          p_payload_redacted: {
            contact_label: contactNames.get(fromId) ?? "",
            message_type: sanitizeText(msg.type, 32) || "text",
            text_length: bodyText.length,
            text_untrusted: bodyText,
            timestamp: sanitizeText(msg.timestamp, 32),
            provider: "whatsapp_cloud_api",
          },
          p_delay_ms: 0,
        });
        if (res?.deduplicated) deduplicated++;
        else enqueued++;
      }

      for (const st of value?.statuses ?? []) {
        const stId = sanitizeText(st.id, 128);
        const state = sanitizeText(st.status, 32);
        if (!stId || !state) continue;

        const { data: res } = await admin.rpc("jcie_enqueue_event", {
          p_user_id: connector.user_id,
          p_connector_id: connector.id,
          p_channel: "whatsapp",
          p_direction: "status",
          p_external_event_id: `status:${stId}:${state}`,
          p_conversation_id: sanitizeText(st.recipient_id, 64),
          p_contact_id: sanitizeText(st.recipient_id, 64),
          p_event_type: "delivery_status",
          p_sender_is_self: true,
          p_payload_redacted: {
            delivery_status: state,
            provider: "whatsapp_cloud_api",
            timestamp: sanitizeText(st.timestamp, 32),
          },
          p_delay_ms: 0,
        });
        if (res?.deduplicated) deduplicated++;
        else enqueued++;
      }

      await admin
        .from("jcie_connectors")
        .update({ last_sync_at: new Date().toISOString(), health_status: "healthy" })
        .eq("id", connector.id);
    }
  }

  return json({ ok: true, enqueued, deduplicated });
});

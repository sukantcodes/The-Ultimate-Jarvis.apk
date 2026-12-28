// Unified authenticated API for JARVIS Communication Intelligence Engine (JCIE).
// All calls require Authorization: Bearer <Supabase user JWT>.
// Never returns plaintext provider secrets, session blobs, or service-role credentials.

import {
  adminClient,
  authenticate,
  encryptSecretEnvelope,
  isValidHttpsUrl,
  json,
  sanitizeText,
  sha256Hex,
  UUID_RE,
} from "./common.ts";

const DEVICE_CLASSES = new Set(["compact_phone", "phone", "foldable", "tablet", "other"]);
const AUTOMATION_MODES = new Set(["disabled", "human_review", "draft_only", "auto_reply"]);
const CHANNELS = new Set(["whatsapp", "voip", "sms_notify"]);
const CALL_KINDS = new Set(["voip_gemini_live", "voip_webrtc", "sim_state_only"]);
const CALL_STATUSES = new Set([
  "ringing",
  "active",
  "human_takeover",
  "ended",
  "missed",
  "declined",
  "failed",
]);

function clampInt(value: unknown, fallback: number, min: number, max: number): number {
  const n = Number(value);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

async function ensureAccount(admin: ReturnType<typeof adminClient>, userId: string) {
  await admin.from("jcie_accounts").upsert({ user_id: userId }, { onConflict: "user_id", ignoreDuplicates: true });
  const { data } = await admin.from("jcie_accounts").select("*").eq("user_id", userId).single();
  return data;
}

async function audit(
  admin: ReturnType<typeof adminClient>,
  entry: {
    userId: string;
    connectorId?: string | null;
    deviceInstallId?: string | null;
    actorType?: "user" | "owner" | "worker" | "webhook" | "mcp" | "system";
    action: string;
    outcome: "ok" | "denied" | "skipped" | "escalated" | "error";
    severity?: "info" | "warning" | "error" | "security";
    summary: string;
    details?: Record<string, unknown>;
  },
) {
  await admin.from("jcie_audit_logs").insert({
    user_id: entry.userId,
    connector_id: entry.connectorId ?? null,
    device_install_id: entry.deviceInstallId ?? null,
    actor_type: entry.actorType ?? "user",
    action: entry.action,
    outcome: entry.outcome,
    severity: entry.severity ?? "info",
    summary: entry.summary.slice(0, 300),
    details: entry.details ?? {},
  });
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const user = await authenticate(req, admin);
    if (!user) return json({ error: "unauthorized" }, 401);

    let body: Record<string, unknown>;
    try {
      const raw = await req.text();
      if (raw.length > 64_000) return json({ error: "payload_too_large" }, 413);
      body = JSON.parse(raw) as Record<string, unknown>;
    } catch {
      return json({ error: "bad_request" }, 400);
    }

    const action = sanitizeText(body.action, 48);
    if (!action) return json({ error: "missing_action" }, 400);

    const { data: allowed } = await admin.rpc("jcie_rate_check", {
      p_bucket: `jcie_api:${user.id}`,
      p_limit: 180,
      p_window_seconds: 60,
    });
    if (allowed === false) return json({ error: "rate_limited" }, 429);

    switch (action) {
      case "status": {
        const [account, connectorsRes, devicesRes, policiesRes, pendingRes, deadRes, workerRes] =
          await Promise.all([
            ensureAccount(admin, user.id),
            admin
              .from("jcie_connectors")
              .select(
                "id, provider_type, provider_official, display_name, status, health_status, account_identifier, last_sync_at, last_error_code, last_error_summary, verified_at, revoked_at, metadata, updated_at",
              )
              .eq("user_id", user.id),
            admin
              .from("jcie_device_profiles")
              .select(
                "install_id, udn_device_id, manufacturer, brand, model, device_class, android_release, api_level, app_version, capabilities, unavailable_reasons, sync_cursor, fcm_token, last_seen_at, revoked_at",
              )
              .eq("user_id", user.id)
              .is("revoked_at", null)
              .order("last_seen_at", { ascending: false })
              .limit(25),
            admin
              .from("jcie_contact_policies")
              .select("id", { count: "exact", head: true })
              .eq("user_id", user.id),
            admin
              .from("jcie_events")
              .select("id", { count: "exact", head: true })
              .eq("user_id", user.id)
              .in("status", ["pending", "retry_scheduled", "processing"]),
            admin
              .from("jcie_dead_letters")
              .select("id", { count: "exact", head: true })
              .eq("user_id", user.id)
              .is("replayed_at", null),
            admin
              .from("jcie_worker_heartbeats")
              .select("worker_id, role, status, version, last_heartbeat_at, last_event_at, queue_lag_ms")
              .order("last_heartbeat_at", { ascending: false })
              .limit(5),
          ]);

        const workers = (workerRes.data ?? []).map((w) => ({
          ...w,
          healthy: Date.now() - new Date(w.last_heartbeat_at).getTime() < 3 * 60 * 1000 && w.status !== "unhealthy",
        }));
        const devices = (devicesRes.data ?? []).map((d) => ({
          install_id: d.install_id,
          udn_device_id: d.udn_device_id,
          manufacturer: d.manufacturer,
          brand: d.brand,
          model: d.model,
          device_class: d.device_class,
          android_release: d.android_release,
          api_level: d.api_level,
          app_version: d.app_version,
          capabilities: d.capabilities,
          unavailable_reasons: d.unavailable_reasons,
          sync_cursor: d.sync_cursor,
          fcm_configured: Boolean(d.fcm_token),
          last_seen_at: d.last_seen_at,
        }));

        return json({
          ok: true,
          account,
          gemini_live_backend_configured: Boolean(Deno.env.get("GEMINI_API_KEY")?.trim()),
          secrets_encryption_configured: Boolean(Deno.env.get("JCIE_MASTER_KEY")?.trim()),
          connectors: connectorsRes.data ?? [],
          devices,
          policies_count: policiesRes.count ?? 0,
          pending_events: pendingRes.count ?? 0,
          dead_letters: deadRes.count ?? 0,
          workers,
        });
      }

      case "gemini_status": {
        return json({
          ok: true,
          backend_token_minting_available: Boolean(Deno.env.get("GEMINI_API_KEY")?.trim()),
          endpoint: "gemini-live-token",
          ephemeral_ttl_seconds: 600,
        });
      }

      case "register_device": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return json({ error: "invalid_install_id" }, 400);
        const udnRaw = sanitizeText(body.udn_device_id, 64);
        const udnDeviceId = udnRaw && UUID_RE.test(udnRaw) ? udnRaw : null;
        const deviceClass = sanitizeText(body.device_class, 24);
        const safeClass = DEVICE_CLASSES.has(deviceClass) ? deviceClass : "phone";

        const capabilities =
          body.capabilities && typeof body.capabilities === "object" && !Array.isArray(body.capabilities)
            ? body.capabilities
            : {};
        const unavailableReasons =
          body.unavailable_reasons &&
          typeof body.unavailable_reasons === "object" &&
          !Array.isArray(body.unavailable_reasons)
            ? body.unavailable_reasons
            : {};

        const { data, error } = await admin
          .from("jcie_device_profiles")
          .upsert(
            {
              user_id: user.id,
              install_id: installId,
              udn_device_id: udnDeviceId,
              manufacturer: sanitizeText(body.manufacturer, 64) || "unknown",
              brand: sanitizeText(body.brand, 64) || "unknown",
              model: sanitizeText(body.model, 80) || "unknown",
              device_class: safeClass,
              android_release: sanitizeText(body.android_release, 24) || "unknown",
              api_level: clampInt(body.api_level, 0, 0, 99),
              app_version: sanitizeText(body.app_version, 40) || "unknown",
              capabilities,
              unavailable_reasons: unavailableReasons,
              revoked_at: null,
              last_seen_at: new Date().toISOString(),
            },
            { onConflict: "user_id,install_id" },
          )
          .select("install_id, device_class, api_level, sync_cursor, last_seen_at")
          .single();

        if (error) return json({ error: "db_error" }, 500);
        return json({ ok: true, device: data });
      }

      case "update_fcm_token": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return json({ error: "invalid_install_id" }, 400);
        const token = sanitizeText(body.fcm_token, 4096) || null;
        await admin
          .from("jcie_device_profiles")
          .update({ fcm_token: token, fcm_updated_at: new Date().toISOString(), last_seen_at: new Date().toISOString() })
          .eq("user_id", user.id)
          .eq("install_id", installId);
        return json({ ok: true, fcm_configured: Boolean(token) });
      }

      case "revoke_device": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return json({ error: "invalid_install_id" }, 400);
        await admin
          .from("jcie_device_profiles")
          .update({ revoked_at: new Date().toISOString(), fcm_token: null })
          .eq("user_id", user.id)
          .eq("install_id", installId);
        await audit(admin, {
          userId: user.id,
          deviceInstallId: installId,
          action: "device_revoke",
          outcome: "ok",
          severity: "security",
          summary: "Device registration revoked and push token cleared",
        });
        return json({ ok: true });
      }

      case "sync_events": {
        const sinceSeq = clampInt(body.since_seq, 0, 0, Number.MAX_SAFE_INTEGER);
        const limit = clampInt(body.limit, 50, 1, 100);
        const { data: events } = await admin
          .from("jcie_events")
          .select(
            "seq, id, channel, direction, conversation_id, contact_id, event_type, status, attempts, last_error, payload_redacted, processed_at, created_at",
          )
          .eq("user_id", user.id)
          .gt("seq", sinceSeq)
          .order("seq", { ascending: true })
          .limit(limit);

        const rows = (events ?? []).map((e) => ({
          ...e,
          payload_redacted: {
            contact_label: (e.payload_redacted as Record<string, unknown>)?.contact_label ?? "",
            message_type: (e.payload_redacted as Record<string, unknown>)?.message_type ?? e.event_type,
            delivery_status: (e.payload_redacted as Record<string, unknown>)?.delivery_status ?? null,
            provider: (e.payload_redacted as Record<string, unknown>)?.provider ?? null,
          },
        }));
        const nextCursor = rows.length > 0 ? rows[rows.length - 1].seq : sinceSeq;
        return json({ ok: true, events: rows, next_cursor: nextCursor });
      }

      case "update_cursor": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return json({ error: "invalid_install_id" }, 400);
        const cursor = clampInt(body.sync_cursor, 0, 0, Number.MAX_SAFE_INTEGER);
        await admin
          .from("jcie_device_profiles")
          .update({ sync_cursor: cursor, last_seen_at: new Date().toISOString() })
          .eq("user_id", user.id)
          .eq("install_id", installId);
        return json({ ok: true, sync_cursor: cursor });
      }

      case "connector_setup_cloud_api": {
        if (!Deno.env.get("JCIE_MASTER_KEY")?.trim()) {
          return json(
            {
              error: "encryption_not_configured",
              message: "Server-side JCIE_MASTER_KEY must be set before storing provider credentials.",
            },
            503,
          );
        }
        const phoneNumberId = sanitizeText(body.phone_number_id, 64);
        const accessToken = sanitizeText(body.access_token, 1024);
        const verifyToken = sanitizeText(body.webhook_verify_token, 256);
        const displayName = sanitizeText(body.display_name, 80) || "WhatsApp Business Cloud API";
        if (!/^[0-9]{5,32}$/.test(phoneNumberId)) {
          return json({ error: "invalid_phone_number_id", message: "Phone Number ID must be numeric." }, 400);
        }
        if (accessToken.length < 20) {
          return json({ error: "invalid_access_token", message: "Access token looks too short." }, 400);
        }

        const verifyHash = verifyToken ? await sha256Hex(verifyToken) : null;
        const { data: connector, error: connErr } = await admin
          .from("jcie_connectors")
          .upsert(
            {
              user_id: user.id,
              provider_type: "whatsapp_cloud_api",
              provider_official: true,
              display_name: displayName,
              status: "connecting",
              health_status: "unknown",
              account_identifier: phoneNumberId,
              webhook_verify_hash: verifyHash,
              last_error_code: null,
              last_error_summary: null,
              revoked_at: null,
              updated_at: new Date().toISOString(),
            },
            { onConflict: "user_id,provider_type" },
          )
          .select("id")
          .single();
        if (connErr || !connector) return json({ error: "db_error" }, 500);

        const tokenEnvelope = await encryptSecretEnvelope(accessToken);
        await admin.from("jcie_encrypted_secrets").upsert(
          {
            user_id: user.id,
            connector_id: connector.id,
            secret_kind: "whatsapp_cloud_token",
            ...tokenEnvelope,
            rotated_at: new Date().toISOString(),
          },
          { onConflict: "user_id,connector_id,secret_kind" },
        );

        // Verify live against Meta Graph API before marking connected.
        let verified = false;
        let verifiedLabel = phoneNumberId;
        let errSummary: string | null = null;
        try {
          const check = await fetch(
            `https://graph.facebook.com/v21.0/${encodeURIComponent(phoneNumberId)}?fields=display_phone_number,verified_name`,
            { headers: { Authorization: `Bearer ${accessToken}` } },
          );
          if (check.ok) {
            const info = (await check.json()) as { display_phone_number?: string; verified_name?: string };
            verified = true;
            verifiedLabel = info.verified_name || info.display_phone_number || phoneNumberId;
          } else {
            errSummary = `Meta Graph API returned HTTP ${check.status}`;
          }
        } catch {
          errSummary = "Unable to reach Meta Graph API for verification";
        }

        const nowIso = new Date().toISOString();
        await admin
          .from("jcie_connectors")
          .update({
            status: verified ? "connected" : "error",
            health_status: verified ? "healthy" : "unhealthy",
            verified_at: verified ? nowIso : null,
            last_sync_at: verified ? nowIso : null,
            last_error_code: verified ? null : "verify_failed",
            last_error_summary: errSummary,
            metadata: { verified_label: verifiedLabel },
            updated_at: nowIso,
          })
          .eq("id", connector.id);

        await audit(admin, {
          userId: user.id,
          connectorId: connector.id,
          action: "whatsapp_cloud_api_setup",
          outcome: verified ? "ok" : "error",
          severity: verified ? "info" : "warning",
          summary: verified
            ? "WhatsApp Business Cloud API verified and connected"
            : `Verification failed: ${errSummary}`,
        });

        return json(
          {
            ok: verified,
            status: verified ? "connected" : "error",
            official: true,
            verified_label: verified ? verifiedLabel : null,
            error: verified ? null : errSummary,
          },
          verified ? 200 : 422,
        );
      }

      case "connector_setup_mcp_bridge": {
        if (!Deno.env.get("JCIE_MASTER_KEY")?.trim()) {
          return json(
            {
              error: "encryption_not_configured",
              message: "Server-side JCIE_MASTER_KEY must be set before storing bridge credentials.",
            },
            503,
          );
        }
        const acknowledged = body.acknowledge_unofficial_risk === true;
        if (!acknowledged) {
          return json(
            {
              error: "consent_required",
              message:
                "You must acknowledge that community WhatsApp Web/MCP bridges are unofficial, subject to breakage, and may risk account restrictions.",
            },
            400,
          );
        }
        const bridgeUrl = sanitizeText(body.bridge_url, 256).replace(/\/+$/, "");
        const bearerToken = sanitizeText(body.bearer_token, 512);
        if (!isValidHttpsUrl(bridgeUrl)) {
          return json({ error: "invalid_bridge_url", message: "Bridge URL must use HTTPS." }, 400);
        }
        if (bearerToken.length < 16) {
          return json({ error: "invalid_bearer_token", message: "Bearer token must be at least 16 chars." }, 400);
        }

        const { data: connector, error: connErr } = await admin
          .from("jcie_connectors")
          .upsert(
            {
              user_id: user.id,
              provider_type: "whatsapp_mcp_bridge",
              provider_official: false,
              display_name: "WhatsApp MCP Bridge (Unofficial)",
              status: "pairing_required",
              health_status: "unknown",
              account_identifier: new URL(bridgeUrl).host,
              metadata: { bridge_url: bridgeUrl, unofficial_risk_acknowledged: true },
              revoked_at: null,
              updated_at: new Date().toISOString(),
            },
            { onConflict: "user_id,provider_type" },
          )
          .select("id")
          .single();
        if (connErr || !connector) return json({ error: "db_error" }, 500);

        const tokenEnvelope = await encryptSecretEnvelope(bearerToken);
        await admin.from("jcie_encrypted_secrets").upsert(
          {
            user_id: user.id,
            connector_id: connector.id,
            secret_kind: "whatsapp_mcp_bearer",
            ...tokenEnvelope,
            rotated_at: new Date().toISOString(),
          },
          { onConflict: "user_id,connector_id,secret_kind" },
        );

        let healthOk = false;
        let pairingState = "pairing_required";
        let errSummary: string | null = null;
        try {
          const check = await fetch(`${bridgeUrl}/health`, {
            headers: { Authorization: `Bearer ${bearerToken}` },
          });
          if (check.ok) {
            const payload = (await check.json().catch(() => ({}))) as { whatsapp_connected?: boolean };
            healthOk = true;
            pairingState = payload.whatsapp_connected ? "connected" : "pairing_required";
          } else {
            errSummary = `Bridge health check returned HTTP ${check.status}`;
          }
        } catch {
          errSummary = "Unable to reach WhatsApp MCP bridge over HTTPS";
        }

        const nowIso = new Date().toISOString();
        await admin
          .from("jcie_connectors")
          .update({
            status: healthOk ? pairingState : "error",
            health_status: healthOk ? (pairingState === "connected" ? "healthy" : "degraded") : "unhealthy",
            verified_at: pairingState === "connected" ? nowIso : null,
            last_sync_at: healthOk ? nowIso : null,
            last_error_code: healthOk ? null : "bridge_unreachable",
            last_error_summary: errSummary,
            updated_at: nowIso,
          })
          .eq("id", connector.id);

        await audit(admin, {
          userId: user.id,
          connectorId: connector.id,
          action: "whatsapp_mcp_bridge_setup",
          outcome: healthOk ? "ok" : "error",
          severity: healthOk ? "info" : "warning",
          summary: healthOk
            ? `Unofficial WhatsApp MCP bridge configured (${pairingState})`
            : `Bridge unreachable: ${errSummary}`,
        });

        return json({
          ok: healthOk,
          status: healthOk ? pairingState : "error",
          official: false,
          error: errSummary,
        });
      }

      case "connector_verify": {
        const providerType = sanitizeText(body.provider_type, 40) || "whatsapp_cloud_api";
        const { data: connector } = await admin
          .from("jcie_connectors")
          .select("id, status, health_status, provider_official, last_sync_at, verified_at, last_error_summary, metadata")
          .eq("user_id", user.id)
          .eq("provider_type", providerType)
          .maybeSingle();

        if (!connector) return json({ ok: true, status: "disconnected", connected: false });
        return json({
          ok: true,
          connected: connector.status === "connected",
          status: connector.status,
          health_status: connector.health_status,
          official: connector.provider_official,
          last_sync_at: connector.last_sync_at,
          verified_at: connector.verified_at,
          last_error_summary: connector.last_error_summary,
        });
      }

      case "connector_pairing_status": {
        const { data: connector } = await admin
          .from("jcie_connectors")
          .select("id, status, health_status, metadata, last_sync_at, last_error_summary")
          .eq("user_id", user.id)
          .eq("provider_type", "whatsapp_mcp_bridge")
          .maybeSingle();
        if (!connector) return json({ ok: true, status: "disconnected", qr_available: false });
        return json({
          ok: true,
          status: connector.status,
          health_status: connector.health_status,
          last_sync_at: connector.last_sync_at,
          last_error_summary: connector.last_error_summary,
          qr_available: connector.status === "pairing_required",
          instructions:
            "Scan the QR code directly from your secured cloud worker pairing session. QR payloads are never cached in Android preferences.",
        });
      }

      case "connector_disconnect": {
        const providerType = sanitizeText(body.provider_type, 40);
        const targetTypes = providerType
          ? [providerType]
          : ["whatsapp_cloud_api", "whatsapp_mcp_bridge"];

        const { data: connectors } = await admin
          .from("jcie_connectors")
          .select("id, provider_type")
          .eq("user_id", user.id)
          .in("provider_type", targetTypes);

        for (const conn of connectors ?? []) {
          await admin.from("jcie_encrypted_secrets").delete().eq("connector_id", conn.id);
          await admin
            .from("jcie_connectors")
            .update({
              status: "revoked",
              health_status: "unknown",
              revoked_at: new Date().toISOString(),
              webhook_verify_hash: null,
              metadata: {},
              updated_at: new Date().toISOString(),
            })
            .eq("id", conn.id);
          await audit(admin, {
            userId: user.id,
            connectorId: conn.id,
            action: "connector_disconnect_revoke",
            outcome: "ok",
            severity: "security",
            summary: `Disconnected and revoked ${conn.provider_type}; encrypted credentials erased`,
          });
        }
        return json({ ok: true, revoked_count: (connectors ?? []).length });
      }

      case "set_pause": {
        const paused = body.paused !== false;
        const reason = sanitizeText(body.reason, 120) || (paused ? "user_emergency_pause" : "user_resumed");
        await ensureAccount(admin, user.id);
        await admin
          .from("jcie_accounts")
          .update({ automation_paused: paused, pause_reason: reason, updated_at: new Date().toISOString() })
          .eq("user_id", user.id);
        await audit(admin, {
          userId: user.id,
          action: paused ? "emergency_pause_enabled" : "automation_resumed",
          outcome: "ok",
          severity: paused ? "warning" : "info",
          summary: paused ? `Automation paused (${reason})` : "Automation resumed by user",
        });
        return json({ ok: true, automation_paused: paused });
      }

      case "set_autonomous_consent": {
        const authorized = body.authorized === true;
        const delayMs = clampInt(body.default_reply_delay_ms, 3500, 0, 60000);
        await ensureAccount(admin, user.id);
        await admin
          .from("jcie_accounts")
          .update({
            autonomous_messaging_authorized: authorized,
            authorized_at: authorized ? new Date().toISOString() : null,
            default_reply_delay_ms: delayMs,
            updated_at: new Date().toISOString(),
          })
          .eq("user_id", user.id);
        await audit(admin, {
          userId: user.id,
          action: authorized ? "autonomous_messaging_authorized" : "autonomous_messaging_revoked",
          outcome: "ok",
          severity: "security",
          summary: authorized
            ? `Autonomous messaging explicitly authorized (delay ${delayMs}ms)`
            : "Autonomous messaging authorization revoked",
        });
        return json({ ok: true, autonomous_messaging_authorized: authorized, default_reply_delay_ms: delayMs });
      }

      case "list_policies": {
        const { data } = await admin
          .from("jcie_contact_policies")
          .select("*")
          .eq("user_id", user.id)
          .order("updated_at", { ascending: false })
          .limit(200);
        return json({ ok: true, policies: data ?? [] });
      }

      case "upsert_policy": {
        const channel = sanitizeText(body.channel, 24) || "whatsapp";
        const contactId = sanitizeText(body.contact_id, 80);
        const mode = sanitizeText(body.automation_mode, 24) || "human_review";
        if (!CHANNELS.has(channel) || !contactId || !AUTOMATION_MODES.has(mode)) {
          return json({ error: "invalid_policy_input" }, 400);
        }
        const { data, error } = await admin
          .from("jcie_contact_policies")
          .upsert(
            {
              user_id: user.id,
              channel,
              contact_id: contactId,
              display_label: sanitizeText(body.display_label, 80),
              automation_mode: mode,
              allow_autonomous_send: mode === "auto_reply" && body.allow_autonomous_send === true,
              reply_delay_ms:
                body.reply_delay_ms == null ? null : clampInt(body.reply_delay_ms, 3500, 0, 60000),
              max_replies_per_hour: clampInt(body.max_replies_per_hour, 6, 0, 60),
              preferred_language: sanitizeText(body.preferred_language, 16) || "auto",
              notes: sanitizeText(body.notes, 300),
              updated_at: new Date().toISOString(),
            },
            { onConflict: "user_id,channel,contact_id" },
          )
          .select("*")
          .single();
        if (error) return json({ error: "db_error" }, 500);
        await audit(admin, {
          userId: user.id,
          action: "contact_policy_updated",
          outcome: "ok",
          summary: `Policy set for ${channel}:${contactId} -> ${mode}`,
        });
        return json({ ok: true, policy: data });
      }

      case "delete_policy": {
        const id = sanitizeText(body.id, 64);
        if (!UUID_RE.test(id)) return json({ error: "invalid_id" }, 400);
        await admin.from("jcie_contact_policies").delete().eq("id", id).eq("user_id", user.id);
        return json({ ok: true });
      }

      case "replay_dead_letter": {
        const id = sanitizeText(body.dead_letter_id, 64);
        if (!UUID_RE.test(id)) return json({ error: "invalid_id" }, 400);
        const { data: replayed } = await admin.rpc("jcie_replay_dead_letter", {
          p_user_id: user.id,
          p_dead_letter_id: id,
        });
        return json({ ok: Boolean(replayed) });
      }

      case "record_call": {
        const kind = sanitizeText(body.call_kind, 32);
        const status = sanitizeText(body.status, 24);
        const direction = body.direction === "outbound" ? "outbound" : "inbound";
        if (!CALL_KINDS.has(kind) || !CALL_STATUSES.has(status)) {
          return json({ error: "invalid_call_record" }, 400);
        }
        const installRaw = sanitizeText(body.device_install_id, 64);
        const { data, error } = await admin
          .from("jcie_call_records")
          .insert({
            user_id: user.id,
            device_install_id: installRaw && UUID_RE.test(installRaw) ? installRaw : null,
            call_kind: kind,
            direction,
            remote_party_label: sanitizeText(body.remote_party_label, 80),
            consent_disclosed: body.consent_disclosed === true,
            human_takeover: body.human_takeover === true,
            duration_seconds: clampInt(body.duration_seconds, 0, 0, 86400),
            status,
            summary_text: sanitizeText(body.summary_text, 1000),
            failure_reason: sanitizeText(body.failure_reason, 200) || null,
            ended_at: status === "ended" || status === "missed" || status === "declined" || status === "failed"
              ? new Date().toISOString()
              : null,
          })
          .select("id, call_kind, status, created_at")
          .single();
        if (error) return json({ error: "db_error" }, 500);
        return json({ ok: true, call: data });
      }

      case "list_calls": {
        const { data } = await admin
          .from("jcie_call_records")
          .select("*")
          .eq("user_id", user.id)
          .order("created_at", { ascending: false })
          .limit(50);
        return json({ ok: true, calls: data ?? [] });
      }

      case "list_audit": {
        const { data } = await admin
          .from("jcie_audit_logs")
          .select("id, actor_type, action, outcome, severity, summary, created_at")
          .eq("user_id", user.id)
          .order("created_at", { ascending: false })
          .limit(50);
        return json({ ok: true, logs: data ?? [] });
      }

      default:
        return json({ error: "unknown_action" }, 400);
    }
  } catch (_err) {
    return json({ error: "server_error" }, 500);
  }
});

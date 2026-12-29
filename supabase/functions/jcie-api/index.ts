// Unified authenticated API for JARVIS Communication Intelligence Engine (JCIE).
// Primary WhatsApp backend: open-source edouard-claude/whatsapp-mcp v0.2.0 (MIT License).
// Meta Cloud API is NOT required and NOT used in the operational path.
// All calls require Authorization: Bearer <Supabase user JWT> and enforce access_blocks.

import {
  adminClient,
  authenticate,
  bridgeFetch,
  decryptSecretEnvelope,
  encryptSecretEnvelope,
  failJson,
  generateMcpToken,
  isAccessBlocked,
  json,
  maskIdentifier,
  normalizeContactId,
  readBoundedJson,
  sanitizeText,
  sha256Hex,
  UUID_RE,
  validatePublicHttpsOrigin,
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
const LANGUAGES = new Set(["auto", "en", "hi", "hinglish", "bn", "mr", "ta", "te", "gu", "kn", "ml", "pa", "ur"]);

const ALLOWED_CAP_KEYS = new Set([
  "microphone_hardware",
  "microphone_permission",
  "notifications",
  "background_unrestricted",
  "voip_full_screen_intent",
  "voip_self_managed_telecom",
  "sim_call_state_detection",
  "sim_call_screening_role",
  "sim_dual_sided_audio_capture",
  "camera",
  "fcm_client_sdk",
  "gemini_live_protocol",
  "android_role_manager",
]);

function clampInt(value: unknown, fallback: number, min: number, max: number): number {
  const n = Number(value);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

function sanitizeCapabilities(raw: unknown): Record<string, boolean> {
  const out: Record<string, boolean> = {};
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return out;
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (ALLOWED_CAP_KEYS.has(k) && typeof v === "boolean") out[k] = v;
  }
  return out;
}

function sanitizeReasons(raw: unknown): Record<string, string> {
  const out: Record<string, string> = {};
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return out;
  let count = 0;
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (count >= 20) break;
    if ((ALLOWED_CAP_KEYS.has(k) || k === "oem_background_note") && typeof v === "string") {
      out[k] = sanitizeText(v, 240);
      count++;
    }
  }
  return out;
}

async function ensureAccount(admin: ReturnType<typeof adminClient>, userId: string) {
  const { error: upErr } = await admin
    .from("jcie_accounts")
    .upsert({ user_id: userId }, { onConflict: "user_id", ignoreDuplicates: true });
  if (upErr) throw new Error("account_ensure_failed");
  const { data, error } = await admin.from("jcie_accounts").select("*").eq("user_id", userId).single();
  if (error || !data) throw new Error("account_fetch_failed");
  return data;
}

async function audit(
  admin: ReturnType<typeof adminClient>,
  entry: {
    userId: string;
    connectorId?: string | null;
    deviceInstallId?: string | null;
    actorType?: "user" | "owner" | "worker" | "bridge" | "mcp" | "system";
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

async function loadBridgeCredentials(
  admin: ReturnType<typeof adminClient>,
  userId: string,
): Promise<{ connectorId: string; origin: string; bearer: string; status: string } | null> {
  const { data: conn } = await admin
    .from("jcie_connectors")
    .select("id, status, metadata")
    .eq("user_id", userId)
    .eq("provider_type", "whatsapp_mcp_bridge")
    .neq("status", "revoked")
    .maybeSingle();
  if (!conn) return null;

  const rawOrigin = String((conn.metadata as Record<string, unknown>)?.bridge_url ?? "");
  const check = validatePublicHttpsOrigin(rawOrigin);
  if (!check.ok) return null;

  const { data: secretRow } = await admin
    .from("jcie_encrypted_secrets")
    .select("ciphertext_b64, iv_b64, auth_tag_b64, key_version")
    .eq("user_id", userId)
    .eq("connector_id", conn.id)
    .eq("secret_kind", "whatsapp_mcp_bearer")
    .maybeSingle();
  if (!secretRow) return null;

  const bearer = await decryptSecretEnvelope(secretRow, {
    userId,
    connectorId: conn.id,
    secretKind: "whatsapp_mcp_bearer",
  });
  return { connectorId: conn.id, origin: check.origin, bearer, status: conn.status };
}

function mapBridgeState(raw: string | undefined, connected: boolean): string {
  if (connected) return "connected";
  switch ((raw ?? "").toLowerCase()) {
    case "pairing":
    case "pairing_required":
      return "pairing";
    case "connecting":
      return "connecting";
    case "reconnecting":
      return "reconnecting";
    case "error":
      return "error";
    default:
      return "disconnected";
  }
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return failJson("method_not_allowed", "POST required.", 405);

  try {
    const admin = adminClient();
    const user = await authenticate(req, admin);
    if (!user) return failJson("unauthorized", "Valid account session required.", 401);

    if (await isAccessBlocked(admin, user.id, req)) {
      return failJson("access_blocked", "Access has been restricted for this account.", 403);
    }

    const parsed = await readBoundedJson(req, 64_000);
    if (!parsed.ok) return failJson(parsed.error, parsed.message, parsed.status);
    const body = parsed.value;

    const action = sanitizeText(body.action, 48);
    if (!action) return failJson("missing_action", "Action is required.", 400);

    const { data: allowed, error: rateErr } = await admin.rpc("jcie_rate_check", {
      p_bucket: `jcie_api:${user.id}`,
      p_limit: 180,
      p_window_seconds: 60,
    });
    // Fail closed if rate limiter is unavailable.
    if (rateErr || allowed !== true) {
      return failJson("rate_limited", "Rate limit exceeded or temporarily unavailable.", 429);
    }

    switch (action) {
      case "status": {
        const [account, connectorsRes, devicesRes, policiesRes, pendingRes, deadRes, workerRes, tokensRes] =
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
                "install_id, udn_device_id, manufacturer, brand, model, device_class, android_release, api_level, app_version, capabilities, unavailable_reasons, sync_cursor, fcm_token, last_seen_at",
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
              .select("status, last_heartbeat_at")
              .order("last_heartbeat_at", { ascending: false })
              .limit(1),
            admin
              .from("jcie_mcp_tokens")
              .select("id", { count: "exact", head: true })
              .eq("user_id", user.id)
              .is("revoked_at", null)
              .gt("expires_at", new Date().toISOString()),
          ]);

        const latestWorker = workerRes.data?.[0];
        const workerOnline = Boolean(
          latestWorker &&
            latestWorker.status !== "unhealthy" &&
            Date.now() - new Date(latestWorker.last_heartbeat_at).getTime() < 3 * 60 * 1000,
        );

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

        const connectors = (connectorsRes.data ?? []).map((c) => ({
          id: c.id,
          provider_type: c.provider_type,
          provider_official: c.provider_official,
          display_name: c.display_name,
          status: c.status,
          health_status: c.health_status,
          account_identifier: c.account_identifier,
          last_sync_at: c.last_sync_at,
          last_error_code: c.last_error_code,
          last_error_summary: c.last_error_summary,
          verified_at: c.verified_at,
          updated_at: c.updated_at,
          mcp_url: (c.metadata as Record<string, unknown>)?.mcp_url ?? null,
        }));

        return json({
          ok: true,
          account,
          gemini_live_backend_configured: Boolean(Deno.env.get("GEMINI_API_KEY")?.trim()),
          secrets_encryption_configured: Boolean(Deno.env.get("JCIE_MASTER_KEY")?.trim()),
          voip_signaling_configured: Boolean(Deno.env.get("VOIP_SIGNALING_URL")?.trim()),
          worker_online: workerOnline,
          worker_last_heartbeat_at: latestWorker?.last_heartbeat_at ?? null,
          mcp_tokens_active: tokensRes.count ?? 0,
          connectors,
          devices,
          policies_count: policiesRes.count ?? 0,
          pending_events: pendingRes.count ?? 0,
          dead_letters: deadRes.count ?? 0,
        });
      }

      case "gemini_status": {
        return json({
          ok: true,
          mode: "byok_only",
          backend_token_minting_available: false,
          note: "JARVIS does not store Gemini API keys on the server. Each user enters their own key on-device.",
        });
      }

      case "voip_config": {
        const signalingUrl = Deno.env.get("VOIP_SIGNALING_URL")?.trim() || "";
        const defaultStuns = "stun:stun.l.google.com:19302,stun:stun1.l.google.com:19302,stun:stun.cloudflare.com:3478";
        const stunUrls = (Deno.env.get("VOIP_STUN_URLS")?.trim() || defaultStuns)
          .split(",")
          .map((s) => s.trim())
          .filter(Boolean);
        const turnUrl = Deno.env.get("VOIP_TURN_URL")?.trim() || "";
        return json({
          ok: true,
          configured: true,
          signaling_mode: signalingUrl ? "custom_wss" : "supabase_realtime",
          signaling_url: signalingUrl || null,
          turn_configured: Boolean(turnUrl),
          ice_servers: [
            ...stunUrls.map((u) => ({ urls: [u] })),
            ...(turnUrl ? [{ urls: [turnUrl] }] : []),
          ],
          message: turnUrl
            ? "Signaling and TURN relay configured."
            : "Public STUN + built-in Supabase Realtime signaling ready. Add a TURN relay for strict symmetric NAT / carrier firewalls.",
        });
      }

      case "register_device": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return failJson("invalid_install_id", "Valid UUID install_id required.", 400);

        let udnDeviceId: string | null = null;
        const udnRaw = sanitizeText(body.udn_device_id, 64);
        if (udnRaw && UUID_RE.test(udnRaw)) {
          const { data: owned } = await admin
            .from("udn_devices")
            .select("id")
            .eq("id", udnRaw)
            .eq("account_id", user.id)
            .maybeSingle();
          if (owned?.id) udnDeviceId = owned.id;
        }

        const deviceClass = sanitizeText(body.device_class, 24);
        const safeClass = DEVICE_CLASSES.has(deviceClass) ? deviceClass : "phone";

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
              capabilities: sanitizeCapabilities(body.capabilities),
              unavailable_reasons: sanitizeReasons(body.unavailable_reasons),
              revoked_at: null,
              last_seen_at: new Date().toISOString(),
            },
            { onConflict: "user_id,install_id" },
          )
          .select("install_id, device_class, api_level, sync_cursor, last_seen_at")
          .single();

        if (error) return failJson("db_error", "Failed to save device compatibility profile.", 500);
        return json({ ok: true, device: data });
      }

      case "update_fcm_token": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return failJson("invalid_install_id", "Valid UUID install_id required.", 400);
        const token = sanitizeText(body.fcm_token, 4096) || null;

        // Prevent cross-account token leakage when a device switches accounts.
        if (token) {
          await admin
            .from("jcie_device_profiles")
            .update({ fcm_token: null, fcm_updated_at: new Date().toISOString() })
            .eq("fcm_token", token)
            .neq("user_id", user.id);
        }

        const { data: updated, error } = await admin
          .from("jcie_device_profiles")
          .update({ fcm_token: token, fcm_updated_at: new Date().toISOString(), last_seen_at: new Date().toISOString() })
          .eq("user_id", user.id)
          .eq("install_id", installId)
          .is("revoked_at", null)
          .select("install_id")
          .maybeSingle();

        if (error) return failJson("db_error", "Failed to update push token.", 500);
        if (!updated) return failJson("device_not_found", "Register this device first or device is revoked.", 404);
        return json({ ok: true, fcm_configured: Boolean(token) });
      }

      case "revoke_device": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return failJson("invalid_install_id", "Valid UUID install_id required.", 400);
        const { error } = await admin
          .from("jcie_device_profiles")
          .update({ revoked_at: new Date().toISOString(), fcm_token: null })
          .eq("user_id", user.id)
          .eq("install_id", installId);
        if (error) return failJson("db_error", "Failed to revoke device.", 500);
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
        const { data: events, error } = await admin
          .from("jcie_events")
          .select(
            "seq, id, channel, direction, conversation_id, event_type, status, attempts, note, last_error, payload_metadata, processed_at, created_at",
          )
          .eq("user_id", user.id)
          .gt("seq", sinceSeq)
          .order("seq", { ascending: true })
          .limit(limit);
        if (error) return failJson("db_error", "Failed to sync events.", 500);

        const rows = events ?? [];
        const nextCursor = rows.length > 0 ? rows[rows.length - 1].seq : sinceSeq;
        return json({ ok: true, events: rows, next_cursor: nextCursor });
      }

      case "update_cursor": {
        const installId = sanitizeText(body.install_id, 64);
        if (!UUID_RE.test(installId)) return failJson("invalid_install_id", "Valid UUID install_id required.", 400);
        const cursor = clampInt(body.sync_cursor, 0, 0, Number.MAX_SAFE_INTEGER);
        const { error } = await admin
          .from("jcie_device_profiles")
          .update({ sync_cursor: cursor, last_seen_at: new Date().toISOString() })
          .eq("user_id", user.id)
          .eq("install_id", installId)
          .is("revoked_at", null)
          .lt("sync_cursor", cursor);
        if (error) return failJson("db_error", "Failed to update sync cursor.", 500);
        return json({ ok: true, sync_cursor: cursor });
      }

      case "connector_setup_mcp_bridge": {
        if (!Deno.env.get("JCIE_MASTER_KEY")?.trim()) {
          return failJson(
            "encryption_not_configured",
            "Server-side JCIE_MASTER_KEY secret must be set before storing WhatsApp-MCP credentials.",
            503,
          );
        }
        if (body.acknowledge_unofficial_risk !== true) {
          return failJson(
            "consent_required",
            "Acknowledge that edouard-claude/whatsapp-mcp v0.2.0 uses WhatsApp Web (unofficial) and carries account-restriction and session-invalidation risks.",
            400,
          );
        }

        const bridgeCheck = validatePublicHttpsOrigin(sanitizeText(body.bridge_url, 256));
        if (!bridgeCheck.ok) {
          return failJson("invalid_bridge_url", bridgeCheck.reason, 400);
        }

        const rawBearer = typeof body.bearer_token === "string" ? body.bearer_token.trim() : "";
        if (rawBearer.length < 24 || rawBearer.length > 512) {
          return failJson("invalid_bearer_token", "Bridge bearer token must be between 24 and 512 characters.", 400);
        }

        let mcpUrl: string | null = null;
        const rawMcpUrl = sanitizeText(body.mcp_url, 256);
        if (rawMcpUrl) {
          try {
            const parsedMcp = new URL(rawMcpUrl);
            const originCheck = validatePublicHttpsOrigin(parsedMcp.origin);
            if (!originCheck.ok) {
              return failJson("invalid_mcp_url", originCheck.reason, 400);
            }
            if (parsedMcp.search || parsedMcp.hash) {
              return failJson("invalid_mcp_url", "MCP endpoint URL must not include query or fragment.", 400);
            }
            mcpUrl = parsedMcp.toString();
          } catch {
            return failJson("invalid_mcp_url", "Invalid MCP server URL.", 400);
          }
        }

        // Prevent hijacking another active user's bridge host.
        const { data: claimed } = await admin
          .from("jcie_connectors")
          .select("user_id")
          .eq("provider_type", "whatsapp_mcp_bridge")
          .eq("account_identifier", bridgeCheck.host)
          .neq("status", "revoked")
          .neq("user_id", user.id)
          .maybeSingle();
        if (claimed) {
          return failJson("bridge_already_registered", "That bridge host is already bound to another account.", 409);
        }

        // Verify live against the bridge BEFORE saving state as connected/pairing.
        let healthOk = false;
        let nextStatus = "error";
        let errSummary: string | null = null;
        let pairedJid: string | null = null;
        try {
          const resp = await bridgeFetch(bridgeCheck.origin, "/health", {
            method: "GET",
            headers: { Authorization: `Bearer ${rawBearer}`, Accept: "application/json" },
          });
          if (resp.status >= 300 && resp.status < 400) {
            errSummary = "Bridge redirected unexpectedly; redirects are blocked for security.";
          } else if (resp.ok) {
            const info = (await resp.json().catch(() => ({}))) as {
              state?: string;
              whatsapp_connected?: boolean;
              phone_jid?: string;
            };
            healthOk = true;
            nextStatus = mapBridgeState(info.state, Boolean(info.whatsapp_connected));
            pairedJid = info.phone_jid ? sanitizeText(info.phone_jid, 80) : null;
          } else if (resp.status === 401 || resp.status === 403) {
            errSummary = "Bridge rejected the bearer token (HTTP " + resp.status + ").";
          } else {
            errSummary = `Bridge health check returned HTTP ${resp.status}.`;
          }
        } catch {
          errSummary = "Unable to reach WhatsApp-MCP bridge over HTTPS (timeout or network error).";
        }

        if (!healthOk) {
          await audit(admin, {
            userId: user.id,
            action: "whatsapp_mcp_bridge_setup",
            outcome: "error",
            severity: "warning",
            summary: `Bridge setup verification failed: ${errSummary}`,
          });
          return failJson("bridge_unreachable", errSummary ?? "Bridge health check failed.", 502);
        }

        const displayName = sanitizeText(body.display_name, 80).replace(/\|/g, " ") || "WhatsApp MCP (edouard-claude)";
        const nowIso = new Date().toISOString();
        const { data: connector, error: connErr } = await admin
          .from("jcie_connectors")
          .upsert(
            {
              user_id: user.id,
              provider_type: "whatsapp_mcp_bridge",
              provider_official: false,
              display_name: displayName,
              status: nextStatus,
              health_status: nextStatus === "connected" ? "healthy" : "degraded",
              account_identifier: bridgeCheck.host,
              metadata: {
                bridge_url: bridgeCheck.origin,
                mcp_url: mcpUrl,
                paired_jid: pairedJid,
                upstream: "edouard-claude/whatsapp-mcp v0.2.0",
                unofficial_risk_acknowledged: true,
              },
              verified_at: nextStatus === "connected" ? nowIso : null,
              last_sync_at: nowIso,
              last_error_code: null,
              last_error_summary: null,
              revoked_at: null,
              updated_at: nowIso,
            },
            { onConflict: "user_id,provider_type" },
          )
          .select("id")
          .single();

        if (connErr || !connector) {
          return failJson("db_error", "Failed to persist connector record.", 500);
        }

        const tokenEnvelope = await encryptSecretEnvelope(rawBearer, {
          userId: user.id,
          connectorId: connector.id,
          secretKind: "whatsapp_mcp_bearer",
        });
        const { error: secErr } = await admin.from("jcie_encrypted_secrets").upsert(
          {
            user_id: user.id,
            connector_id: connector.id,
            secret_kind: "whatsapp_mcp_bearer",
            ...tokenEnvelope,
            rotated_at: nowIso,
          },
          { onConflict: "user_id,connector_id,secret_kind" },
        );
        if (secErr) {
          await admin.from("jcie_connectors").delete().eq("id", connector.id);
          return failJson("secret_store_failed", "Failed to store encrypted bridge credential.", 500);
        }

        await audit(admin, {
          userId: user.id,
          connectorId: connector.id,
          action: "whatsapp_mcp_bridge_setup",
          outcome: "ok",
          severity: "info",
          summary: `Verified & saved WhatsApp-MCP bridge (status=${nextStatus})`,
        });

        return json({
          ok: true,
          connector_id: connector.id,
          status: nextStatus,
          official: false,
          mcp_url: mcpUrl,
        });
      }

      case "connector_verify": {
        const creds = await loadBridgeCredentials(admin, user.id);
        if (!creds) {
          return json({ ok: true, connected: false, status: "disconnected", health_status: "unknown" });
        }

        let nextStatus = "error";
        let healthStatus = "unhealthy";
        let errSummary: string | null = null;
        let lastSync: string | null = null;
        try {
          const resp = await bridgeFetch(creds.origin, "/health", {
            method: "GET",
            headers: { Authorization: `Bearer ${creds.bearer}`, Accept: "application/json" },
          });
          if (resp.ok) {
            const info = (await resp.json().catch(() => ({}))) as {
              state?: string;
              whatsapp_connected?: boolean;
              last_error?: string;
            };
            nextStatus = mapBridgeState(info.state, Boolean(info.whatsapp_connected));
            healthStatus = nextStatus === "connected" ? "healthy" : nextStatus === "error" ? "unhealthy" : "degraded";
            errSummary = info.last_error ? sanitizeText(info.last_error, 200) : null;
            lastSync = new Date().toISOString();
          } else {
            errSummary = `Bridge health returned HTTP ${resp.status}`;
          }
        } catch {
          errSummary = "Bridge unreachable (network error or timeout).";
        }

        await admin
          .from("jcie_connectors")
          .update({
            status: nextStatus,
            health_status: healthStatus,
            last_sync_at: lastSync ?? undefined,
            verified_at: nextStatus === "connected" ? lastSync : undefined,
            last_error_summary: errSummary,
            updated_at: new Date().toISOString(),
          })
          .eq("id", creds.connectorId);

        return json({
          ok: true,
          connected: nextStatus === "connected",
          status: nextStatus,
          health_status: healthStatus,
          official: false,
          last_sync_at: lastSync,
          last_error_summary: errSummary,
        });
      }

      case "connector_pairing_start": {
        const creds = await loadBridgeCredentials(admin, user.id);
        if (!creds) return failJson("not_configured", "Configure the WhatsApp-MCP bridge URL and token first.", 404);
        const resp = await bridgeFetch(creds.origin, "/api/pairing/start", {
          method: "POST",
          headers: { Authorization: `Bearer ${creds.bearer}`, Accept: "application/json" },
        });
        if (!resp.ok) return failJson("pairing_start_failed", `Bridge returned HTTP ${resp.status}.`, 502);
        const info = (await resp.json().catch(() => ({}))) as { state?: string; qr_code?: string; expires_in_seconds?: number };
        await admin
          .from("jcie_connectors")
          .update({ status: info.qr_code ? "pairing" : "connecting", updated_at: new Date().toISOString() })
          .eq("id", creds.connectorId);
        return json({
          ok: true,
          status: sanitizeText(info.state, 32) || "pairing",
          qr_code: sanitizeText(info.qr_code, 1024) || null,
          expires_in_seconds: clampInt(info.expires_in_seconds, 60, 0, 300),
        });
      }

      case "connector_pairing_qr":
      case "connector_pairing_status": {
        const creds = await loadBridgeCredentials(admin, user.id);
        if (!creds) {
          return json({ ok: true, status: "disconnected", qr_available: false, qr_code: null });
        }
        try {
          const resp = await bridgeFetch(creds.origin, "/api/pairing", {
            method: "GET",
            headers: { Authorization: `Bearer ${creds.bearer}`, Accept: "application/json" },
          });
          if (!resp.ok) return failJson("pairing_fetch_failed", `Bridge returned HTTP ${resp.status}.`, 502);
          const info = (await resp.json().catch(() => ({}))) as {
            state?: string;
            qr_code?: string;
            expires_in_seconds?: number;
            paired_jid?: string;
          };
          const mapped = mapBridgeState(info.state, info.state === "connected");
          const qr = sanitizeText(info.qr_code, 1024) || null;
          await admin
            .from("jcie_connectors")
            .update({
              status: mapped,
              health_status: mapped === "connected" ? "healthy" : "degraded",
              verified_at: mapped === "connected" ? new Date().toISOString() : undefined,
              last_sync_at: new Date().toISOString(),
              updated_at: new Date().toISOString(),
            })
            .eq("id", creds.connectorId);
          return json({
            ok: true,
            status: mapped,
            qr_available: Boolean(qr),
            qr_code: qr,
            expires_in_seconds: clampInt(info.expires_in_seconds, 0, 0, 300),
            paired_jid: info.paired_jid ? maskIdentifier(info.paired_jid) : null,
            instructions: qr
              ? "Open WhatsApp on your phone → Linked Devices → Link a Device, and scan this QR code. QR payloads are never cached in Android preferences."
              : mapped === "connected"
              ? "WhatsApp session is paired and connected."
              : "Tap Start QR Pairing to generate a fresh code.",
          });
        } catch {
          return failJson("bridge_unreachable", "Could not fetch live pairing status from bridge.", 502);
        }
      }

      case "connector_reconnect": {
        const creds = await loadBridgeCredentials(admin, user.id);
        if (!creds) return failJson("not_configured", "WhatsApp-MCP bridge is not configured.", 404);
        const resp = await bridgeFetch(creds.origin, "/api/reconnect", {
          method: "POST",
          headers: { Authorization: `Bearer ${creds.bearer}`, Accept: "application/json" },
        });
        if (!resp.ok) return failJson("reconnect_failed", `Bridge reconnect returned HTTP ${resp.status}.`, 502);
        await admin
          .from("jcie_connectors")
          .update({ status: "reconnecting", updated_at: new Date().toISOString() })
          .eq("id", creds.connectorId);
        return json({ ok: true, status: "reconnecting" });
      }

      case "connector_disconnect": {
        const creds = await loadBridgeCredentials(admin, user.id);
        if (creds) {
          // Best-effort remote WhatsApp logout so session keys aren't orphaned.
          try {
            await bridgeFetch(creds.origin, "/api/disconnect", {
              method: "POST",
              headers: { Authorization: `Bearer ${creds.bearer}` },
            }, 5000);
          } catch {
            // Local revocation still proceeds unconditionally.
          }
        }

        const { data: connectors } = await admin
          .from("jcie_connectors")
          .select("id, provider_type")
          .eq("user_id", user.id)
          .neq("status", "revoked");

        for (const conn of connectors ?? []) {
          await admin.from("jcie_encrypted_secrets").delete().eq("connector_id", conn.id);
          await admin
            .from("jcie_events")
            .update({ status: "skipped", note: "connector_revoked", transient_payload: null, processed_at: new Date().toISOString() })
            .eq("connector_id", conn.id)
            .in("status", ["pending", "retry_scheduled"]);
          await admin
            .from("jcie_connectors")
            .update({
              status: "revoked",
              health_status: "unknown",
              revoked_at: new Date().toISOString(),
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
            summary: `Disconnected and revoked ${conn.provider_type}; encrypted secrets cleared`,
          });
        }

        return json({ ok: true, revoked_count: (connectors ?? []).length });
      }

      case "issue_mcp_token": {
        const label = sanitizeText(body.label, 64) || "Android Chatbox MCP";
        const plaintext = generateMcpToken();
        const tokenHash = await sha256Hex(plaintext);
        const expiresAt = new Date(Date.now() + 90 * 24 * 3600 * 1000).toISOString();

        const { data, error } = await admin
          .from("jcie_mcp_tokens")
          .insert({
            user_id: user.id,
            token_hash: tokenHash,
            label,
            expires_at: expiresAt,
          })
          .select("id, label, expires_at")
          .single();
        if (error || !data) return failJson("db_error", "Failed to issue MCP token.", 500);

        await audit(admin, {
          userId: user.id,
          action: "mcp_token_issued",
          outcome: "ok",
          severity: "security",
          summary: `Issued per-user MCP token (${label})`,
        });

        // Returned exactly once; only SHA-256 hash is stored server-side.
        return json({ ok: true, token: plaintext, token_id: data.id, label: data.label, expires_at: data.expires_at });
      }

      case "revoke_mcp_token": {
        const tokenId = sanitizeText(body.token_id, 64);
        if (tokenId && !UUID_RE.test(tokenId)) return failJson("invalid_id", "Invalid token_id UUID.", 400);
        let q = admin
          .from("jcie_mcp_tokens")
          .update({ revoked_at: new Date().toISOString() })
          .eq("user_id", user.id)
          .is("revoked_at", null);
        if (tokenId) q = q.eq("id", tokenId);
        const { error } = await q;
        if (error) return failJson("db_error", "Failed to revoke MCP token.", 500);
        await audit(admin, {
          userId: user.id,
          action: "mcp_token_revoked",
          outcome: "ok",
          severity: "security",
          summary: tokenId ? "Revoked MCP token" : "Revoked all active MCP tokens",
        });
        return json({ ok: true });
      }

      case "set_pause": {
        const paused = body.paused !== false;
        const reason = sanitizeText(body.reason, 120) || (paused ? "user_emergency_pause" : "user_resumed");
        await ensureAccount(admin, user.id);
        const { error } = await admin
          .from("jcie_accounts")
          .update({ automation_paused: paused, pause_reason: reason, updated_at: new Date().toISOString() })
          .eq("user_id", user.id);
        if (error) return failJson("db_error", "Failed to update pause state.", 500);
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
        const { error } = await admin
          .from("jcie_accounts")
          .update({
            autonomous_messaging_authorized: authorized,
            authorized_at: authorized ? new Date().toISOString() : null,
            default_reply_delay_ms: delayMs,
            updated_at: new Date().toISOString(),
          })
          .eq("user_id", user.id);
        if (error) return failJson("db_error", "Failed to update autonomous consent.", 500);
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
        const { data, error } = await admin
          .from("jcie_contact_policies")
          .select("*")
          .eq("user_id", user.id)
          .order("updated_at", { ascending: false })
          .limit(200);
        if (error) return failJson("db_error", "Failed to load contact policies.", 500);
        return json({ ok: true, policies: data ?? [] });
      }

      case "upsert_policy": {
        const channel = sanitizeText(body.channel, 24) || "whatsapp";
        const contactId = normalizeContactId(sanitizeText(body.contact_id, 80));
        const mode = sanitizeText(body.automation_mode, 24) || "human_review";
        const lang = sanitizeText(body.preferred_language, 16).toLowerCase() || "auto";
        if (!CHANNELS.has(channel) || !contactId || !AUTOMATION_MODES.has(mode)) {
          return failJson("invalid_policy_input", "Provide valid channel, contact ID, and automation mode.", 400);
        }
        const safeLang = LANGUAGES.has(lang) ? lang : "auto";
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
              preferred_language: safeLang,
              notes: sanitizeText(body.notes, 300),
              updated_at: new Date().toISOString(),
            },
            { onConflict: "user_id,channel,contact_id" },
          )
          .select("*")
          .single();
        if (error) return failJson("db_error", "Failed to save contact policy.", 500);
        await audit(admin, {
          userId: user.id,
          action: "contact_policy_updated",
          outcome: "ok",
          summary: `Policy updated for ${channel} contact ${maskIdentifier(contactId)} -> ${mode}`,
        });
        return json({ ok: true, policy: data });
      }

      case "delete_policy": {
        const id = sanitizeText(body.id, 64);
        if (!UUID_RE.test(id)) return failJson("invalid_id", "Valid policy UUID required.", 400);
        const { error } = await admin.from("jcie_contact_policies").delete().eq("id", id).eq("user_id", user.id);
        if (error) return failJson("db_error", "Failed to delete contact policy.", 500);
        await audit(admin, {
          userId: user.id,
          action: "contact_policy_deleted",
          outcome: "ok",
          summary: "Contact automation policy deleted",
        });
        return json({ ok: true });
      }

      case "replay_dead_letter": {
        const id = sanitizeText(body.dead_letter_id, 64);
        if (!UUID_RE.test(id)) return failJson("invalid_id", "Valid dead_letter_id UUID required.", 400);
        const { data: replayed, error } = await admin.rpc("jcie_replay_dead_letter", {
          p_user_id: user.id,
          p_dead_letter_id: id,
        });
        if (error) return failJson("db_error", "Failed to replay dead letter.", 500);
        await audit(admin, {
          userId: user.id,
          action: "dead_letter_replay",
          outcome: replayed ? "ok" : "skipped",
          severity: "warning",
          summary: replayed ? "Re-queued dead-letter event for retry" : "Dead-letter replay rejected (expired or missing)",
        });
        return json({ ok: Boolean(replayed) });
      }

      case "record_call": {
        const kind = sanitizeText(body.call_kind, 32);
        const status = sanitizeText(body.status, 24);
        const direction = body.direction === "outbound" ? "outbound" : "inbound";
        if (!CALL_KINDS.has(kind) || !CALL_STATUSES.has(status)) {
          return failJson("invalid_call_record", "Invalid call_kind or status.", 400);
        }
        let deviceInstallId: string | null = null;
        const installRaw = sanitizeText(body.device_install_id, 64);
        if (installRaw && UUID_RE.test(installRaw)) {
          const { data: dev } = await admin
            .from("jcie_device_profiles")
            .select("install_id")
            .eq("user_id", user.id)
            .eq("install_id", installRaw)
            .maybeSingle();
          if (dev?.install_id) deviceInstallId = dev.install_id;
        }
        const startedRaw = sanitizeText(body.started_at, 40);
        const startedAt = startedRaw && !Number.isNaN(Date.parse(startedRaw))
          ? new Date(startedRaw).toISOString()
          : new Date().toISOString();
        const isTerminal = status === "ended" || status === "missed" || status === "declined" || status === "failed";
        const { data, error } = await admin
          .from("jcie_call_records")
          .insert({
            user_id: user.id,
            device_install_id: deviceInstallId,
            call_kind: kind,
            direction,
            remote_party_label: sanitizeText(body.remote_party_label, 80),
            consent_disclosed: body.consent_disclosed === true,
            human_takeover: body.human_takeover === true,
            duration_seconds: clampInt(body.duration_seconds, 0, 0, 86400),
            status,
            summary_text: sanitizeText(body.summary_text, 1000),
            failure_reason: sanitizeText(body.failure_reason, 200) || null,
            started_at: startedAt,
            ended_at: isTerminal ? new Date().toISOString() : null,
          })
          .select("id, call_kind, status, created_at")
          .single();
        if (error) return failJson("db_error", "Failed to record call audit entry.", 500);
        return json({ ok: true, call: data });
      }

      case "list_calls": {
        const { data, error } = await admin
          .from("jcie_call_records")
          .select("*")
          .eq("user_id", user.id)
          .order("created_at", { ascending: false })
          .limit(50);
        if (error) return failJson("db_error", "Failed to list calls.", 500);
        return json({ ok: true, calls: data ?? [] });
      }

      case "list_audit": {
        const { data, error } = await admin
          .from("jcie_audit_logs")
          .select("id, actor_type, action, outcome, severity, summary, created_at")
          .eq("user_id", user.id)
          .order("created_at", { ascending: false })
          .limit(50);
        if (error) return failJson("db_error", "Failed to load audit log.", 500);
        return json({ ok: true, logs: data ?? [] });
      }

      case "termux_runtime_report": {
        const ALLOWED_STATUSES = new Set([
          "disconnected",
          "pairing",
          "connecting",
          "connected",
          "reconnecting",
          "paused",
          "session_expired",
          "error",
          "revoked",
        ]);
        const ALLOWED_HEALTH = new Set(["healthy", "degraded", "unhealthy", "unknown"]);
        const rawStatus = sanitizeText(body.status, 32).toLowerCase();
        const status = ALLOWED_STATUSES.has(rawStatus) ? rawStatus : "error";
        const rawHealth = sanitizeText(body.health_status, 24).toLowerCase();
        const healthStatus = ALLOWED_HEALTH.has(rawHealth) ? rawHealth : "unknown";
        const rawAcct = sanitizeText(body.account_identifier, 80);
        const maskedAcct = rawAcct ? maskIdentifier(rawAcct) : null;
        const errCode = sanitizeText(body.last_error_code, 64) || null;
        const errSummary = sanitizeText(body.last_error_summary, 280) || null;
        const toolCount = clampInt(body.tool_count, 0, 0, 500);
        const nowIso = new Date().toISOString();

        const meta = {
          runtime: "termux",
          upstream: "edouard-claude/whatsapp-mcp",
          upstream_version: sanitizeText(body.upstream_version, 24) || "0.2.0",
          tool_count: toolCount,
          termux_installed: body.termux_installed === true,
          bridge_alive: body.bridge_alive === true,
          mcp_alive: body.mcp_alive === true,
          architecture: sanitizeText(body.architecture, 32) || "unknown",
          last_reported_at: nowIso,
        };

        const { data: conn, error: upsertErr } = await admin
          .from("jcie_connectors")
          .upsert(
            {
              user_id: user.id,
              provider_type: "edouard_whatsapp_mcp_termux",
              provider_official: false,
              display_name: "WhatsApp MCP (Termux)",
              status,
              health_status: healthStatus,
              account_identifier: status === "revoked" || status === "disconnected" ? null : maskedAcct,
              last_error_code: status === "connected" ? null : errCode,
              last_error_summary: status === "connected" ? null : errSummary,
              last_sync_at: status === "connected" ? nowIso : undefined,
              verified_at: status === "connected" ? nowIso : undefined,
              revoked_at: status === "revoked" ? nowIso : null,
              metadata: meta,
              updated_at: nowIso,
            },
            { onConflict: "user_id,provider_type" },
          )
          .select("id, provider_type, status, health_status, account_identifier, last_sync_at, metadata")
          .single();
        if (upsertErr) return failJson("db_error", "Failed to save Termux runtime status.", 500);
        return json({ ok: true, connector: conn });
      }

      default:
        return failJson("unknown_action", `Unsupported JCIE action: ${action}`, 400);
    }
  } catch (_err) {
    return failJson("server_error", "Internal server error.", 500);
  }
});

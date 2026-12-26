// JARVIS Universal Device Network API.
// POST { action, ...args } with:
//   Authorization: Bearer <Supabase user access token>          (account authentication)
//   X-UDN-Device / X-UDN-Ts / X-UDN-Nonce / X-UDN-Sig            (device authentication, ECDSA P-256 over the body)
// Every state change runs through service_role-only SQL functions; clients hold no table privileges.
import type { SupabaseClient } from "npm:@supabase/supabase-js@2.45.4";
import { adminClient, authenticate, json } from "./common.ts";
import { CAPABILITIES, isKnownCapability, needsSourceConfirmation } from "./catalog.ts";
import { canonicalRequest, fingerprint, importPublicKey, sha256Hex, verifySignature } from "./sigcrypto.ts";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const NONCE = /^[A-Za-z0-9_-]{16,64}$/;
const PRIVATE_IPV4 = /^(10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|172\.(1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})$/;
const ONLINE_WINDOW_MS = 135_000; // three 45 s heartbeats: one missed beat never flips a device offline
const CLOCK_SKEW_S = 120;
const MAX_TTL_S = 600;
// All JARVIS accounts share one network; the signed-in account is recorded per device in udn_devices.account_id.
const NETWORK_ID = "00000000-0000-4000-8000-0000000000a1";

type Row = Record<string, any>;
class ApiError extends Error {
  constructor(public status: number, public code: string, public detail?: Row) { super(code); }
}
const fail = (status: number, code: string, detail?: Row): never => { throw new ApiError(status, code, detail); };
const str = (v: unknown, max: number): string | null =>
  typeof v === "string" && v.trim() ? v.trim().slice(0, max) : null;
const isOnline = (d: Row): boolean =>
  d.status === "authorized" && !!d.last_seen_at && Date.now() - Date.parse(d.last_seen_at) <= ONLINE_WINDOW_MS;

interface Ctx {
  admin: SupabaseClient;
  ownerId: string;
  userId: string;
  userEmail: string | null;
  emailVerified: boolean;
  device: Row | null; // null only for `register`
  body: Row;
  isParent: boolean;
  slot: number | null;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const admin = adminClient();
  try {
    const user = await authenticate(req, admin);
    if (!user) return json({ error: "unauthorized" }, 401);

    const raw = await req.text();
    if (raw.length > 32_768) fail(413, "payload_too_large");
    let body: Row;
    try { body = JSON.parse(raw); } catch { return fail(400, "bad_request"); }
    if (!body || typeof body !== "object" || Array.isArray(body)) fail(400, "bad_request");
    const action = str(body.action, 40) ?? fail(400, "bad_request");

    const ts = req.headers.get("x-udn-ts") ?? "";
    const nonce = req.headers.get("x-udn-nonce") ?? "";
    const sig = req.headers.get("x-udn-sig") ?? "";
    const deviceHeader = req.headers.get("x-udn-device") ?? "";
    if (!/^\d{9,12}$/.test(ts) || Math.abs(Date.now() / 1000 - Number(ts)) > CLOCK_SKEW_S) fail(401, "stale_request");
    if (!NONCE.test(nonce) || !sig) fail(401, "bad_signature");
    const bodyHash = await sha256Hex(raw);

    let device: Row | null = null;
    if (action === "register") {
      const pk = str(body.public_key, 200) ?? fail(400, "bad_request");
      if (!(await verifySignature(pk, canonicalRequest(action, "register", ts, nonce, bodyHash), sig))) fail(401, "bad_signature");
    } else {
      if (!UUID.test(deviceHeader)) fail(401, "bad_signature");
      const { data } = await admin.from("udn_devices").select("*").eq("id", deviceHeader).eq("owner_id", NETWORK_ID).eq("account_id", user.id).maybeSingle();
      device = data;
      if (!device) fail(401, "unknown_device");
      if (!(await verifySignature(device!.public_key, canonicalRequest(action, deviceHeader, ts, nonce, bodyHash), sig))) {
        fail(401, "bad_signature");
      }
      if (device!.status === "revoked") fail(403, "device_revoked");
      // Replay protection: a (device, nonce) pair is accepted exactly once inside the freshness window.
      const { data: fresh, error } = await admin.rpc("udn_register_nonce", { p_device: device!.id, p_nonce: nonce });
      if (error) fail(500, "server_error");
      if (!fresh) fail(409, "replayed_request");
    }

    const limitKey = `${user.id}:${device?.id ?? "register"}:${action === "send_command" ? "cmd" : action === "redeem_pairing" ? "pair" : "gen"}`;
    const [max, windowS] = action === "send_command" ? [30, 60] : action === "redeem_pairing" ? [8, 600] : action === "register" ? [10, 600] : [240, 60];
    const { data: allowed, error: rateError } = await admin.rpc("udn_rate_check", { p_key: limitKey, p_max: max, p_window_seconds: windowS });
    if (rateError) fail(500, "server_error");
    if (allowed === false) fail(429, "rate_limited");

    // Banned accounts are refused everywhere (parents can never be banned: the ban function refuses them).
    const { data: banned, error: banError } = await admin.from("udn_bans").select("account_id").eq("account_id", user.id).maybeSingle();
    if (banError) fail(500, "server_error");
    if (banned) fail(403, "account_banned");

    const email = typeof user.email === "string" ? user.email.trim().toLowerCase() : null;
    const emailVerified = !!(user.email_confirmed_at || (user as any).confirmed_at);
    let isParent = false, slot: number | null = null;
    if (email && emailVerified) {
      const { data: parentEmail, error: parentEmailError } = await admin
        .from("udn_parent_emails").select("slot").eq("email", email).maybeSingle();
      if (parentEmailError) fail(500, "server_error");
      if (parentEmail) { isParent = true; slot = parentEmail.slot; }
    }
    const ctx: Ctx = {
      admin, ownerId: NETWORK_ID, userId: user.id, userEmail: email,
      emailVerified, device, body, isParent, slot,
    };

    const handler = HANDLERS[action];
    if (!handler) fail(400, "unknown_action");
    // Pending devices may only enrol; everything else needs an authorized device.
    if (device && device.status !== "authorized" && !PENDING_OK.has(action)) fail(403, "device_not_authorized");
    return json({ ok: true, ...(await handler!(ctx)) });
  } catch (e) {
    if (e instanceof ApiError) return json({ ok: false, error: e.code, ...(e.detail ?? {}) }, e.status);
    console.error("udn-api internal error", (e as Error)?.message);
    return json({ ok: false, error: "server_error" }, 500);
  }
});

const PENDING_OK = new Set(["me", "heartbeat", "update_capabilities"]);
const requireParent = (c: Ctx) => { if (!c.isParent) fail(403, "parent_required"); };
const rpc = async (c: Ctx, fn: string, args: Row): Promise<any> => {
  const { data, error } = await c.admin.rpc(fn, args);
  if (error) { console.error("udn rpc failed", fn, error.code); fail(500, "server_error"); }
  return data;
};

const HANDLERS: Record<string, (c: Ctx) => Promise<Row>> = {
  async register(c) {
    const b = c.body;
    const publicKey = str(b.public_key, 200) ?? fail(400, "bad_request");
    if (!(await importPublicKey(publicKey!))) fail(400, "invalid_public_key");
    const platform = b.platform === "windows" ? "windows" : b.platform === "android" ? "android" : fail(400, "bad_request");
    const name = str(b.name, 60) ?? fail(400, "bad_request");
    const fp = await fingerprint(publicKey!);
    const { data: existing } = await c.admin.from("udn_devices").select("id,status,account_id").eq("owner_id", c.ownerId).eq("key_fingerprint", fp).maybeSingle();
    if (existing && existing.account_id !== c.userId) fail(403, "device_conflict");
    if (existing?.status === "revoked") fail(403, "device_revoked", { hint: "regenerate_identity" });
    const fields = {
      account_email: c.userEmail,
      platform, manufacturer: str(b.manufacturer, 60), model: str(b.model, 80),
      os_version: str(b.os_version, 40), app_version: str(b.app_version, 40),
    };
    let id: string, status: string;
    if (existing) {
      id = existing.id; status = existing.status;
      await c.admin.from("udn_devices").update(fields).eq("id", id);
    } else {
      const { data, error } = await c.admin.from("udn_devices")
        .insert({ owner_id: c.ownerId, account_id: c.userId, account_email: c.userEmail, name, public_key: publicKey, key_fingerprint: fp, ...fields })
        .select("id,status").single();
      if (error || !data) fail(500, "server_error");
      id = data!.id; status = data!.status;
      await rpc(c, "udn_audit", { p_owner: c.ownerId, p_actor: id, p_action: "device_registered", p_target: id, p_detail: { platform } });
    }
    // Role is decided by the server from the verified account e-mail, never by anything the client says.
    let parentSlot: number | null = null;
    if (c.userEmail && c.emailVerified) {
      const { data: pe } = await c.admin.from("udn_parent_emails").select("slot").eq("email", c.userEmail).maybeSingle();
      parentSlot = pe?.slot ?? null;
    }
    const enrolled = await rpc(c, "udn_auto_enroll", { p_owner: c.ownerId, p_device: id, p_slot: parentSlot });
    if (!enrolled?.ok) fail(409, enrolled?.error ?? "enroll_failed");
    await rpc(c, "udn_supersede_devices", { p_owner: c.ownerId, p_device: id });
    const { count } = await c.admin.from("udn_parent_assignments").select("slot", { count: "exact", head: true }).eq("owner_id", c.ownerId);
    return { device_id: id, status: enrolled.status ?? status, role: enrolled.role, slot: enrolled.slot ?? null, parents_exist: (count ?? 0) > 0 };
  },

  async me(c) {
    const { data: parents } = await c.admin.from("udn_parent_assignments").select("slot,device_id").eq("owner_id", c.ownerId);
    return {
      device: pickDevice(c.device!), slot: c.slot, is_parent: c.isParent,
      parents_exist: (parents?.length ?? 0) > 0, free_parent_slots: 2 - (parents?.length ?? 0),
    };
  },

  async decide_device(c) {
    requireParent(c);
    const target = UUID.test(c.body.target) ? c.body.target : fail(400, "bad_request");
    const decision = c.body.decision === "authorize" ? "authorize" : c.body.decision === "reject" ? "reject" : fail(400, "bad_request");
    const r = await rpc(c, "udn_decide_device", { p_owner: c.ownerId, p_actor: c.device!.id, p_target: target, p_decision: decision });
    if (!r?.ok) fail(409, r?.error ?? "decision_failed");
    return {};
  },

  async revoke(c) {
    const target = UUID.test(c.body.target) ? c.body.target : fail(400, "bad_request");
    const r = await rpc(c, "udn_revoke_device", { p_owner: c.ownerId, p_actor: c.device!.id, p_target: target });
    if (!r?.ok) fail(r?.error === "not_found" ? 404 : 403, r?.error ?? "revoke_failed");
    return {};
  },

  async rename(c) {
    requireParent(c);
    const target = UUID.test(c.body.target) ? c.body.target : fail(400, "bad_request");
    const name = str(c.body.name, 60) ?? fail(400, "bad_request");
    const { data } = await c.admin.from("udn_devices").update({ name }).eq("id", target).eq("owner_id", c.ownerId).neq("status", "revoked").select("id");
    if (!data?.length) fail(404, "not_found");
    await rpc(c, "udn_audit", { p_owner: c.ownerId, p_actor: c.device!.id, p_action: "device_renamed", p_target: target, p_detail: null });
    return {};
  },

  async heartbeat(c) {
    const b = c.body;
    const battery = Number.isInteger(b.battery_pct) && b.battery_pct >= 0 && b.battery_pct <= 100 ? b.battery_pct : null;
    const conn = ["wifi", "cellular", "ethernet", "other", "unknown"].includes(b.connection_type) ? b.connection_type : null;
    const lanHost = typeof b.lan_host === "string" && PRIVATE_IPV4.test(b.lan_host) ? b.lan_host : null;
    const lanPort = lanHost && Number.isInteger(b.lan_port) && b.lan_port >= 1024 && b.lan_port <= 65535 ? b.lan_port : null;
    await rpc(c, "udn_heartbeat", {
      p_device: c.device!.id, p_battery: battery, p_charging: typeof b.charging === "boolean" ? b.charging : null,
      p_conn: conn, p_lan_host: lanPort ? lanHost : null, p_lan_port: lanPort,
    });
    if (Math.random() < 0.02) await rpc(c, "udn_prune", {});
    let pending = 0;
    if (c.device!.status === "authorized") {
      await rpc(c, "udn_expire_commands", { p_owner: c.ownerId });
      const { count } = await c.admin.from("udn_command_queue").select("id", { count: "exact", head: true })
        .eq("target_device_id", c.device!.id).in("status", ["queued", "delivered"]).gt("expires_at", new Date().toISOString());
      pending = count ?? 0;
    }
    return { status: c.device!.status, pending_commands: pending, server_time: new Date().toISOString() };
  },

  async update_capabilities(c) {
    const list = Array.isArray(c.body.capabilities) ? c.body.capabilities.slice(0, 64) : fail(400, "bad_request");
    const rows: Row[] = [];
    for (const x of list as Row[]) {
      const cap = str(x?.capability, 60);
      if (!cap || !isKnownCapability(cap) || !CAPABILITIES[cap].platforms.includes(c.device!.platform)) continue;
      rows.push({
        device_id: c.device!.id, capability: cap, available: x.available === true, reason: str(x.reason, 200),
        os_permission: str(x.os_permission, 80),
        permission_granted: typeof x.permission_granted === "boolean" ? x.permission_granted : null,
        updated_at: new Date().toISOString(),
      });
    }
    if (rows.length) {
      const { error } = await c.admin.from("udn_device_capabilities").upsert(rows, { onConflict: "device_id,capability" });
      if (error) fail(500, "server_error");
    }
    const perms = Array.isArray(c.body.permissions) ? c.body.permissions.slice(0, 40) : [];
    const prow = (perms as Row[]).filter((p) => str(p?.permission, 80) && typeof p.granted === "boolean")
      .map((p) => ({ device_id: c.device!.id, permission: str(p.permission, 80), granted: p.granted, updated_at: new Date().toISOString() }));
    if (prow.length) await c.admin.from("udn_device_permissions").upsert(prow, { onConflict: "device_id,permission" });
    return { stored: rows.length };
  },

  async set_policy(c) {
    requireParent(c);
    const target = UUID.test(c.body.target) ? c.body.target : fail(400, "bad_request");
    const { data: targetDevice, error: targetError } = await c.admin.from("udn_devices")
      .select("id").eq("id", target).eq("owner_id", c.ownerId).maybeSingle();
    if (targetError) fail(500, "server_error");
    if (!targetDevice) fail(404, "not_found");
    const cap = str(c.body.capability, 60);
    const policy = ["default", "allow", "confirm", "deny"].includes(c.body.policy) ? c.body.policy : fail(400, "bad_request");
    if (!cap || !isKnownCapability(cap)) fail(400, "unknown_capability");
    const { data } = await c.admin.from("udn_device_capabilities").update({ policy }).eq("device_id", target).eq("capability", cap).select("device_id");
    if (!data?.length) fail(404, "not_found");
    await rpc(c, "udn_audit", { p_owner: c.ownerId, p_actor: c.device!.id, p_action: "policy_changed", p_target: target, p_detail: { capability: cap, policy } });
    return {};
  },

  async list_devices(c) {
    if (!c.isParent) return listForChild(c);
    const [devices, parents, parentEmails, caps, groups, members] = await Promise.all([
      c.admin.from("udn_devices").select("*").eq("owner_id", c.ownerId).order("created_at"),
      c.admin.from("udn_parent_assignments").select("slot,device_id").eq("owner_id", c.ownerId),
      c.admin.from("udn_parent_emails").select("email,slot"),
      c.admin.from("udn_device_capabilities").select("*"),
      c.admin.from("udn_device_groups").select("*").eq("owner_id", c.ownerId),
      c.admin.from("udn_device_group_members").select("*"),
    ]);
    if (devices.error || parents.error || parentEmails.error || caps.error || groups.error || members.error) fail(500, "server_error");
    // Show each phone once: no revoked rows, no rows that never connected, and no silent older twin of a newer row.
    const live = (devices.data ?? []).filter((d: Row) => d.status !== "revoked" && (d.last_seen_at || Date.now() - Date.parse(d.created_at) < 15 * 60_000));
    const sameHw = (a: Row, b: Row) => a.account_id === b.account_id && a.platform === b.platform && (a.manufacturer ?? "") === (b.manufacturer ?? "") && (a.model ?? "") === (b.model ?? "");
    const visible = live.filter((d: Row) => isOnline(d) || !live.some((o: Row) => o.id !== d.id && sameHw(o, d) && Date.parse(o.created_at) > Date.parse(d.created_at)));
    devices.data = visible;
    const ids = new Set((devices.data ?? []).map((d: Row) => d.id));
    const slotOf = new Map((parents.data ?? []).map((p: Row) => [p.device_id, p.slot]));
    const parentSlotByEmail = new Map((parentEmails.data ?? []).map((p: Row) => [String(p.email).toLowerCase(), p.slot]));
    return {
      self_id: c.device!.id,
      devices: (devices.data ?? []).map((d: Row) => ({
        ...pickDevice(d), parent_slot: parentSlotByEmail.get(String(d.account_email ?? "").toLowerCase()) ?? slotOf.get(d.id) ?? null, online: isOnline(d),
        capabilities: (caps.data ?? []).filter((x: Row) => x.device_id === d.id).map(pickCapability),
      })),
      groups: (groups.data ?? []).map((g: Row) => ({
        id: g.id, name: g.name,
        device_ids: (members.data ?? []).filter((m: Row) => m.group_id === g.id && ids.has(m.device_id)).map((m: Row) => m.device_id),
      })),
    };
  },

  async send_command(c) {
    const b = c.body;
    const target = UUID.test(b.target) ? b.target : fail(400, "bad_request");
    const cap = str(b.capability, 60) ?? fail(400, "bad_request");
    if (!isKnownCapability(cap)) fail(400, "unknown_capability");
    const cmdNonce = typeof b.command_nonce === "string" && NONCE.test(b.command_nonce) ? b.command_nonce : fail(400, "bad_request");
    const params = b.params && typeof b.params === "object" && !Array.isArray(b.params) ? b.params : {};
    const ttl = Math.min(MAX_TTL_S, Math.max(10, Number.isInteger(b.ttl_seconds) ? b.ttl_seconds : 60));

    // Idempotency: a retried send with the same nonce returns the original command and never enqueues twice.
    const { data: dup } = await c.admin.from("udn_command_queue").select("id,status").eq("source_device_id", c.device!.id).eq("nonce", cmdNonce).maybeSingle();
    if (dup) return { command_id: dup.id, status: dup.status, duplicate: true };

    if (target === c.device!.id) fail(400, "self_target");
    const { data: tgt } = await c.admin.from("udn_devices").select("*").eq("id", target).eq("owner_id", c.ownerId).maybeSingle();
    if (!tgt) fail(404, "target_not_found");
    if (tgt!.status !== "authorized") fail(403, "target_not_authorized");
    const spec = CAPABILITIES[cap];
    // Parents may command anyone (including each other); children only circle co-members, never parents.
    if (!(await mayCommand(c, c.device!.id, target))) fail(403, c.isParent ? "target_not_allowed" : "not_allowed");
    if (!c.isParent && spec.sensitivity === "high") fail(403, "parent_required");
    if (!spec.platforms.includes(tgt!.platform)) fail(422, "capability_unsupported", { reason: `Not available on ${tgt!.platform}.` });
    if (!isOnline(tgt!)) fail(409, "target_offline", { last_seen_at: tgt!.last_seen_at });

    const { data: row } = await c.admin.from("udn_device_capabilities").select("*").eq("device_id", target).eq("capability", cap).maybeSingle();
    if (!row || !row.available) fail(422, "capability_unavailable", { reason: row?.reason ?? "The device has not reported this capability." });
    if (row!.policy === "deny") fail(403, "denied_by_policy");
    if (row!.permission_granted === false) fail(422, "permission_missing", { permission: row!.os_permission });

    const requiresConsent = spec.targetConsent || row!.policy === "confirm";
    if ((needsSourceConfirmation(cap) || row!.policy === "confirm") && b.confirmed !== true) {
      fail(412, "confirmation_required", { sensitivity: spec.sensitivity });
    }
    const now = Date.now();
    const { data: cmd, error } = await c.admin.from("udn_command_queue").insert({
      owner_id: c.ownerId, source_device_id: c.device!.id, target_device_id: target, capability: cap, params,
      nonce: cmdNonce, sensitivity: spec.sensitivity, requires_consent: requiresConsent,
      created_at: new Date(now).toISOString(), expires_at: new Date(now + ttl * 1000).toISOString(),
    }).select("id,status,expires_at").single();
    if (error || !cmd) {
      if (error?.code === "23505") { // lost a race with a concurrent retry of the same nonce
        const { data: again } = await c.admin.from("udn_command_queue").select("id,status").eq("source_device_id", c.device!.id).eq("nonce", cmdNonce).single();
        if (again) return { command_id: again.id, status: again.status, duplicate: true };
      }
      fail(500, "server_error");
    }
    await rpc(c, "udn_audit", {
      p_owner: c.ownerId, p_actor: c.device!.id, p_action: "command_sent", p_target: target,
      p_detail: { capability: cap, sensitivity: spec.sensitivity, command_id: cmd!.id },
    });
    return { command_id: cmd!.id, status: cmd!.status, expires_at: cmd!.expires_at, target_online: true, requires_consent: requiresConsent };
  },

  async poll_commands(c) {
    await rpc(c, "udn_expire_commands", { p_owner: c.ownerId });
    const rows = await rpc(c, "udn_claim_commands", { p_device: c.device!.id, p_limit: 5 });
    // Re-check at delivery time that the sender is still allowed to command this device
    // (parent account, or a child sharing a circle with it).
    const checks = await Promise.all(((rows ?? []) as Row[]).map(async (r) => ({
      deviceId: r.source_device_id,
      ok: await mayCommand(c, r.source_device_id, c.device!.id),
    })));
    const allowedIds = new Set(checks.filter((p) => p.ok).map((p) => p.deviceId));
    const out: Row[] = [];
    for (const r of (rows ?? []) as Row[]) {
      if (!allowedIds.has(r.source_device_id)) {
        await rpc(c, "udn_report_result", { p_device: c.device!.id, p_command: r.id, p_status: "rejected", p_result: null, p_error_code: "source_not_allowed", p_error_message: "Sender is no longer allowed to control this device." });
        continue;
      }
      out.push({
        id: r.id, source_device_id: r.source_device_id, capability: r.capability, params: r.params, sensitivity: r.sensitivity,
        requires_consent: r.requires_consent, created_at: r.created_at, expires_at: r.expires_at, delivery_count: r.delivery_count,
      });
    }
    return { commands: out };
  },

  async ack(c) {
    const id = UUID.test(c.body.command_id) ? c.body.command_id : fail(400, "bad_request");
    return { acked: await rpc(c, "udn_ack_command", { p_device: c.device!.id, p_command: id }) };
  },

  async report_result(c) {
    const b = c.body;
    const id = UUID.test(b.command_id) ? b.command_id : fail(400, "bad_request");
    const status = ["running", "succeeded", "failed", "rejected"].includes(b.status) ? b.status : fail(400, "bad_request");
    const result = b.result && typeof b.result === "object" ? b.result : null;
    if (result && JSON.stringify(result).length > 12_000) fail(413, "result_too_large");
    const outcome = await rpc(c, "udn_report_result", {
      p_device: c.device!.id, p_command: id, p_status: status, p_result: result,
      p_error_code: str(b.error_code, 60), p_error_message: str(b.error_message, 300),
    });
    if (outcome === "not_found") fail(404, "not_found");
    return { outcome };
  },

  async command_status(c) {
    const id = UUID.test(c.body.command_id) ? c.body.command_id : fail(400, "bad_request");
    await rpc(c, "udn_expire_commands", { p_owner: c.ownerId });
    const { data } = await c.admin.from("udn_command_queue").select("*").eq("id", id).eq("owner_id", c.ownerId).maybeSingle();
    if (!data || (!c.isParent && data.source_device_id !== c.device!.id)) fail(404, "not_found");
    const { data: events } = await c.admin.from("udn_command_events").select("event,created_at,device_id").eq("command_id", id).order("id");
    return { command: pickCommand(data!), events: events ?? [] };
  },

  async list_commands(c) {
    const limit = Math.min(100, Math.max(1, Number.isInteger(c.body.limit) ? c.body.limit : 30));
    let q = c.admin.from("udn_command_queue").select("*").eq("owner_id", c.ownerId).order("created_at", { ascending: false }).limit(limit);
    if (!c.isParent) q = q.eq("source_device_id", c.device!.id);
    else if (UUID.test(c.body.device_id)) q = q.or(`target_device_id.eq.${c.body.device_id},source_device_id.eq.${c.body.device_id}`);
    const { data } = await q;
    return { commands: (data ?? []).map(pickCommand) };
  },

  async list_sessions(c) {
    requireParent(c);
    const dev = UUID.test(c.body.device_id) ? c.body.device_id : fail(400, "bad_request");
    const { data: d } = await c.admin.from("udn_devices").select("id").eq("id", dev).eq("owner_id", c.ownerId).maybeSingle();
    if (!d) fail(404, "not_found");
    const { data } = await c.admin.from("udn_device_sessions").select("*").eq("device_id", dev).order("started_at", { ascending: false }).limit(30);
    return { sessions: data ?? [] };
  },

  async audit_list(c) {
    requireParent(c);
    const limit = Math.min(200, Math.max(1, Number.isInteger(c.body.limit) ? c.body.limit : 50));
    const { data } = await c.admin.from("udn_audit_logs").select("id,action,actor_device_id,target_device_id,detail,created_at")
      .eq("owner_id", c.ownerId).order("id", { ascending: false }).limit(limit);
    return { events: data ?? [] };
  },


  async send_message(c) {
    const text = str(c.body.text, 500) ?? fail(400, "bad_request");
    const wanted: string[] = Array.isArray(c.body.targets) ? c.body.targets.filter((t: unknown) => typeof t === "string" && UUID.test(t)).slice(0, 50) : [];
    if (!wanted.length) fail(400, "bad_request");
    const { data: ok, error: msgRateError } = await c.admin.rpc("udn_rate_check", { p_key: `${c.device!.id}:msg`, p_max: 30, p_window_seconds: 600 });
    if (msgRateError) fail(500, "server_error");
    if (ok === false) fail(429, "rate_limited");
    const { data: targets, error: targetsError } = await c.admin.from("udn_devices").select("id,name,platform,status")
      .eq("owner_id", c.ownerId).eq("status", "authorized").in("id", wanted).neq("id", c.device!.id);
    if (targetsError) fail(500, "server_error");
    const targetList: Row[] = targets ?? [];
    if (!c.isParent) {
      const keep: Row[] = [];
      for (const t of targetList) if (await mayCommand(c, c.device!.id, t.id)) keep.push(t);
      targetList.splice(0, targetList.length, ...keep);
    }
    if (!targetList.length) fail(404, "target_not_found");
    const title = `Message from ${c.device!.name}`.slice(0, 60);
    const now = Date.now();
    const results: Row[] = [];
    for (const t of targetList) {
      let commandId: string | null = null;
      const { data: cmd } = await c.admin.from("udn_command_queue").insert({
        owner_id: c.ownerId, source_device_id: c.device!.id, target_device_id: t.id, capability: "notify.show",
        params: { text, title }, nonce: crypto.randomUUID().replace(/-/g, ""), sensitivity: "low", requires_consent: false,
        created_at: new Date(now).toISOString(), expires_at: new Date(now + 10 * 60_000).toISOString(),
      }).select("id").single();
      commandId = cmd?.id ?? null;
      const { data: m } = await c.admin.from("udn_messages").insert({
        owner_id: c.ownerId, from_device_id: c.device!.id, to_device_id: t.id, body: text, command_id: commandId,
      }).select("id").single();
      results.push({ message_id: m?.id ?? null, to: t.id, command_id: commandId });
    }
    await rpc(c, "udn_audit", { p_owner: c.ownerId, p_actor: c.device!.id, p_action: "message_sent", p_target: null, p_detail: { count: results.length } });
    return { sent: results };
  },

  async list_messages(c) {
    const limit = Math.min(100, Math.max(1, Number.isInteger(c.body.limit) ? c.body.limit : 50));
    let q = c.admin.from("udn_messages").select("id,from_device_id,to_device_id,body,command_id,created_at")
      .eq("owner_id", c.ownerId).order("created_at", { ascending: false }).limit(limit);
    // Parents see every message; any other device sees what it sent or received.
    if (!c.isParent) q = q.or(`to_device_id.eq.${c.device!.id},from_device_id.eq.${c.device!.id}`);
    const { data: rows } = await q;
    const cmdIds = (rows ?? []).map((r: Row) => r.command_id).filter(Boolean);
    const { data: cmds } = cmdIds.length
      ? await c.admin.from("udn_command_queue").select("id,status,error_code").in("id", cmdIds)
      : { data: [] as Row[] };
    const st = new Map((cmds ?? []).map((x: Row) => [x.id, x]));
    return {
      messages: (rows ?? []).map((r: Row) => ({
        ...r, delivery: st.get(r.command_id)?.status ?? null, delivery_error: st.get(r.command_id)?.error_code ?? null,
      })),
    };
  },

  async ban(c) {
    requireParent(c);
    const target = UUID.test(c.body.target) ? c.body.target : fail(400, "bad_request");
    const r = await rpc(c, "udn_ban_device_account", { p_owner: c.ownerId, p_actor: c.device!.id, p_target: target, p_reason: str(c.body.reason, 200) ?? "" });
    if (!r?.ok) fail(r?.error === "not_found" ? 404 : 403, r?.error ?? "ban_failed");
    return {};
  },

  async unban(c) {
    requireParent(c);
    const id = UUID.test(c.body.account_id) ? c.body.account_id : fail(400, "bad_request");
    await c.admin.from("udn_bans").delete().eq("account_id", id);
    await rpc(c, "udn_audit", { p_owner: c.ownerId, p_actor: c.device!.id, p_action: "account_unbanned", p_target: null, p_detail: null });
    return {};
  },

  async list_bans(c) {
    requireParent(c);
    const { data } = await c.admin.from("udn_bans").select("account_id,email,reason,created_at").order("created_at", { ascending: false }).limit(100);
    return { bans: data ?? [] };
  },

  // Minimal list of other child devices, so a child can pick who to invite into a circle.
  async directory(c) {
    const { data } = await c.admin.from("udn_devices").select("id,name,platform,status,last_seen_at,account_email")
      .eq("owner_id", c.ownerId).eq("status", "authorized").neq("id", c.device!.id);
    const out: Row[] = [];
    for (const d of data ?? []) {
      if (await rpc(c, "udn_is_parent_device", { p_owner: c.ownerId, p_device: d.id }) === true) continue;
      out.push({ id: d.id, name: d.name, platform: d.platform, online: isOnline(d) });
    }
    return { devices: out };
  },

  async create_circle(c) {
    if (c.isParent) fail(403, "child_only");
    const name = str(c.body.name, 40) ?? fail(400, "bad_request");
    const { count } = await c.admin.from("udn_circles").select("id", { count: "exact", head: true }).eq("created_by", c.device!.id);
    if ((count ?? 0) >= 10) fail(429, "too_many_circles");
    const { data, error } = await c.admin.from("udn_circles").insert({ owner_id: c.ownerId, name, created_by: c.device!.id }).select("id").single();
    if (error) fail(error.code === "23505" ? 409 : 500, error.code === "23505" ? "circle_exists" : "server_error");
    await c.admin.from("udn_circle_members").insert({ circle_id: data!.id, device_id: c.device!.id, status: "member", invited_by: c.device!.id });
    return { circle_id: data!.id };
  },

  async invite_circle(c) {
    if (c.isParent) fail(403, "child_only");
    const cid = UUID.test(c.body.circle_id) ? c.body.circle_id : fail(400, "bad_request");
    const did = UUID.test(c.body.device_id) ? c.body.device_id : fail(400, "bad_request");
    const { data: circle } = await c.admin.from("udn_circles").select("id,created_by").eq("id", cid).eq("owner_id", c.ownerId).maybeSingle();
    if (!circle || circle.created_by !== c.device!.id) fail(403, "not_circle_owner");
    const { data: tgt } = await c.admin.from("udn_devices").select("id,status").eq("id", did).eq("owner_id", c.ownerId).maybeSingle();
    if (!tgt || tgt.status !== "authorized" || did === c.device!.id) fail(404, "target_not_found");
    if (await rpc(c, "udn_is_parent_device", { p_owner: c.ownerId, p_device: did }) === true) fail(403, "cannot_invite_parent");
    const { data: ex } = await c.admin.from("udn_circle_members").select("status").eq("circle_id", cid).eq("device_id", did).maybeSingle();
    if (ex) return { status: ex.status };
    const { error } = await c.admin.from("udn_circle_members").insert({ circle_id: cid, device_id: did, status: "invited", invited_by: c.device!.id });
    if (error) fail(500, "server_error");
    return { status: "invited" };
  },

  async respond_circle(c) {
    const cid = UUID.test(c.body.circle_id) ? c.body.circle_id : fail(400, "bad_request");
    const { data: m } = await c.admin.from("udn_circle_members").select("status").eq("circle_id", cid).eq("device_id", c.device!.id).maybeSingle();
    if (!m || m.status !== "invited") fail(404, "not_found");
    if (c.body.accept === true) await c.admin.from("udn_circle_members").update({ status: "member" }).eq("circle_id", cid).eq("device_id", c.device!.id);
    else await c.admin.from("udn_circle_members").delete().eq("circle_id", cid).eq("device_id", c.device!.id);
    return { status: c.body.accept === true ? "member" : "declined" };
  },

  async leave_circle(c) {
    const cid = UUID.test(c.body.circle_id) ? c.body.circle_id : fail(400, "bad_request");
    await c.admin.from("udn_circle_members").delete().eq("circle_id", cid).eq("device_id", c.device!.id);
    return {};
  },

  async remove_circle_member(c) {
    const cid = UUID.test(c.body.circle_id) ? c.body.circle_id : fail(400, "bad_request");
    const did = UUID.test(c.body.device_id) ? c.body.device_id : fail(400, "bad_request");
    const { data: circle } = await c.admin.from("udn_circles").select("created_by").eq("id", cid).eq("owner_id", c.ownerId).maybeSingle();
    if (!circle) fail(404, "not_found");
    if (!c.isParent && circle!.created_by !== c.device!.id) fail(403, "not_circle_owner");
    await c.admin.from("udn_circle_members").delete().eq("circle_id", cid).eq("device_id", did);
    return {};
  },

  async delete_circle(c) {
    const cid = UUID.test(c.body.circle_id) ? c.body.circle_id : fail(400, "bad_request");
    const { data: circle } = await c.admin.from("udn_circles").select("created_by").eq("id", cid).eq("owner_id", c.ownerId).maybeSingle();
    if (!circle) fail(404, "not_found");
    if (!c.isParent && circle!.created_by !== c.device!.id) fail(403, "not_circle_owner");
    await c.admin.from("udn_circles").delete().eq("id", cid);
    return {};
  },

  async list_circles(c) {
    return { circles: await circlesFor(c, c.isParent ? null : c.device!.id) };
  },

  async create_group(c) {
    requireParent(c);
    const name = str(c.body.name, 40) ?? fail(400, "bad_request");
    const { data, error } = await c.admin.from("udn_device_groups").insert({ owner_id: c.ownerId, name }).select("id").single();
    if (error) fail(error.code === "23505" ? 409 : 500, error.code === "23505" ? "group_exists" : "server_error");
    return { group_id: data!.id };
  },

  async delete_group(c) {
    requireParent(c);
    const id = UUID.test(c.body.group_id) ? c.body.group_id : fail(400, "bad_request");
    await c.admin.from("udn_device_groups").delete().eq("id", id).eq("owner_id", c.ownerId);
    return {};
  },

  async group_members(c) {
    requireParent(c);
    const gid = UUID.test(c.body.group_id) ? c.body.group_id : fail(400, "bad_request");
    const did = UUID.test(c.body.device_id) ? c.body.device_id : fail(400, "bad_request");
    const [g, d] = await Promise.all([
      c.admin.from("udn_device_groups").select("id").eq("id", gid).eq("owner_id", c.ownerId).maybeSingle(),
      c.admin.from("udn_devices").select("id").eq("id", did).eq("owner_id", c.ownerId).maybeSingle(),
    ]);
    if (!g.data || !d.data) fail(404, "not_found");
    if (c.body.remove === true) await c.admin.from("udn_device_group_members").delete().eq("group_id", gid).eq("device_id", did);
    else await c.admin.from("udn_device_group_members").upsert({ group_id: gid, device_id: did });
    return {};
  },
};

const mayCommand = async (c: Ctx, source: string, target: string): Promise<boolean> =>
  (await rpc(c, "udn_may_command", { p_owner: c.ownerId, p_source: source, p_target: target })) === true;

// Circles visible to a device (all circles for a parent when deviceId is null) with member names and statuses.
async function circlesFor(c: Ctx, deviceId: string | null): Promise<Row[]> {
  let ids: string[] | null = null;
  if (deviceId) {
    const { data } = await c.admin.from("udn_circle_members").select("circle_id").eq("device_id", deviceId);
    ids = (data ?? []).map((m: Row) => m.circle_id);
    if (!ids.length) return [];
  }
  let cq = c.admin.from("udn_circles").select("id,name,created_by,created_at").eq("owner_id", c.ownerId);
  if (ids) cq = cq.in("id", ids);
  const { data: circles } = await cq;
  const cids = (circles ?? []).map((x: Row) => x.id);
  if (!cids.length) return [];
  const { data: members } = await c.admin.from("udn_circle_members").select("circle_id,device_id,status").in("circle_id", cids);
  const devIds = [...new Set((members ?? []).map((m: Row) => m.device_id))];
  const { data: devs } = await c.admin.from("udn_devices").select("id,name,platform,status,last_seen_at").in("id", devIds);
  const byId = new Map((devs ?? []).map((d: Row) => [d.id, d]));
  return (circles ?? []).map((g: Row) => ({
    id: g.id, name: g.name, created_by: g.created_by,
    my_status: deviceId ? ((members ?? []).find((m: Row) => m.circle_id === g.id && m.device_id === deviceId)?.status ?? null) : null,
    members: (members ?? []).filter((m: Row) => m.circle_id === g.id && byId.get(m.device_id)?.status === "authorized").map((m: Row) => ({
      device_id: m.device_id, status: m.status, name: byId.get(m.device_id)?.name, platform: byId.get(m.device_id)?.platform,
      online: isOnline(byId.get(m.device_id) ?? {}),
    })),
  }));
}

// A child sees itself and the accepted members of its circles (never parents), with their capabilities.
async function listForChild(c: Ctx): Promise<Row> {
  const circles = await circlesFor(c, c.device!.id);
  const peerIds = new Set<string>([c.device!.id]);
  for (const g of circles) if (g.my_status === "member") for (const m of g.members) if (m.status === "member") peerIds.add(m.device_id);
  const [devices, caps] = await Promise.all([
    c.admin.from("udn_devices").select("*").eq("owner_id", c.ownerId).in("id", [...peerIds]),
    c.admin.from("udn_device_capabilities").select("*").in("device_id", [...peerIds]),
  ]);
  if (devices.error || caps.error) fail(500, "server_error");
  return {
    self_id: c.device!.id,
    devices: (devices.data ?? []).map((d: Row) => ({
      ...pickDevice(d), parent_slot: null, online: isOnline(d),
      capabilities: (caps.data ?? []).filter((x: Row) => x.device_id === d.id).map(pickCapability),
    })),
    groups: [],
    circles,
  };
}

function pickDevice(d: Row): Row {
  return {
    id: d.id, platform: d.platform, name: d.name, manufacturer: d.manufacturer, model: d.model, os_version: d.os_version,
    app_version: d.app_version, status: d.status, battery_pct: d.battery_pct, battery_charging: d.battery_charging,
    connection_type: d.connection_type, lan_host: d.lan_host, lan_port: d.lan_port, last_seen_at: d.last_seen_at,
    created_at: d.created_at, key_fingerprint: d.key_fingerprint,
  };
}
const pickCapability = (x: Row): Row => ({
  capability: x.capability, available: x.available, reason: x.reason, os_permission: x.os_permission,
  permission_granted: x.permission_granted, policy: x.policy,
});
const pickCommand = (r: Row): Row => ({
  id: r.id, source_device_id: r.source_device_id, target_device_id: r.target_device_id, capability: r.capability,
  sensitivity: r.sensitivity, status: r.status, created_at: r.created_at, expires_at: r.expires_at,
  acked_at: r.acked_at, completed_at: r.completed_at, result: r.result, error_code: r.error_code, error_message: r.error_message,
});

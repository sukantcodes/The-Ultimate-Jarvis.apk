// Owner dashboard request handler. All authorization happens here, server-side.
//
//   POST { action: "verify", password }      -> { token, expires_at }   (needs a signed-in user)
//   POST { action: "summary" | "trends" | "devices" | "ips" | "events" | "logout", ... }
//        needs: Authorization: Bearer <user access token>  AND  x-dashboard-session: <token from verify>
//
// The owner password is never stored: only a bcrypt hash supplied via the OWNER_PASSWORD_HASH secret
// is compared. Dashboard session tokens are random, only their SHA-256 hash is stored, they expire
// quickly, and they are bound to the user that verified. Nothing here logs request bodies.

// deno-lint-ignore no-explicit-any
type Admin = any;
export interface AuthedUser { id: string }

export interface Deps {
  env: (name: string) => string | undefined;
  admin: Admin;
  authenticate: (req: Request) => Promise<AuthedUser | null>;
  clientIp: (req: Request) => string | null;
  verifyPassword: (password: string, hash: string) => Promise<boolean>;
  randomToken: () => string;
  sha256Hex: (value: string) => Promise<string>;
  now: () => Date;
}

const json = (body: unknown, status = 200, extra: Record<string, string> = {}): Response =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store", ...extra },
  });

const GENERIC_DENIED = { error: "invalid_credentials", message: "Access denied." };
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const IP_LIKE = /^[0-9a-fA-F:.]{2,45}$/;
const SAFE_TERM = /^[A-Za-z0-9 ._-]{1,40}$/;

function pageParams(body: Record<string, unknown>) {
  const page = Math.max(0, Math.min(10_000, Number(body.page) || 0));
  const size = Math.max(1, Math.min(50, Number(body.page_size) || 20));
  return { from: page * size, to: page * size + size - 1, page, size };
}

export function createHandler(d: Deps) {
  const ownerIds = (): string[] | null => {
    const raw = d.env("OWNER_USER_IDS")?.trim();
    return raw ? raw.split(",").map((s) => s.trim().toLowerCase()).filter(Boolean) : null;
  };
  const isAllowedUser = (id: string) => {
    const ids = ownerIds();
    return ids === null || ids.includes(id.toLowerCase());
  };

  async function settings() {
    const { data } = await d.admin.from("owner_settings").select("*").eq("id", true).single();
    return {
      ttl: data?.session_ttl_seconds ?? 900,
      maxFailed: data?.max_failed_attempts ?? 5,
      lockout: data?.lockout_seconds ?? 900,
      ipRetentionDays: data?.ip_retention_days ?? 30,
      eventRetentionDays: data?.event_retention_days ?? 90,
    };
  }

  async function verify(req: Request, user: AuthedUser, body: Record<string, unknown>): Promise<Response> {
    const hash = d.env("OWNER_PASSWORD_HASH");
    if (!hash) return json({ error: "unavailable", message: "Dashboard is not configured." }, 503);

    const s = await settings();
    const ip = d.clientIp(req);
    const keys = [`u:${user.id}`, ...(ip ? [`ip:${ip}`] : [])];

    const { data: lockedUntil } = await d.admin.rpc("owner_locked_until", { p_keys: keys });
    if (lockedUntil) {
      const retry = Math.max(1, Math.ceil((new Date(lockedUntil).getTime() - d.now().getTime()) / 1000));
      return json({ error: "locked", message: "Too many attempts. Try again later.", retry_after: retry }, 429,
        { "Retry-After": String(retry) });
    }

    const password = typeof body.password === "string" ? body.password : "";
    // bcrypt only uses the first 72 bytes; refuse absurd inputs instead of hashing them.
    const ok = password.length > 0 && password.length <= 128 &&
      isAllowedUser(user.id) && await d.verifyPassword(password, hash);

    if (!ok) {
      await d.admin.rpc("register_owner_failure", {
        p_keys: keys, p_max: s.maxFailed, p_lockout_seconds: s.lockout,
      });
      return json(GENERIC_DENIED, 401);
    }

    for (const key of keys) await d.admin.rpc("clear_owner_failures", { p_key: key });
    const token = d.randomToken();
    const expires = new Date(d.now().getTime() + s.ttl * 1000);
    const { error } = await d.admin.from("dashboard_sessions").insert({
      token_hash: await d.sha256Hex(token), user_id: user.id, expires_at: expires.toISOString(),
    });
    if (error) return json({ error: "server_error" }, 500);
    return json({ token, expires_at: expires.toISOString(), ttl_seconds: s.ttl });
  }

  /** Returns the live session row for the presented token, or null. */
  async function requireSession(req: Request, user: AuthedUser) {
    const token = req.headers.get("x-dashboard-session") ?? "";
    if (token.length < 32 || token.length > 128 || !isAllowedUser(user.id)) return null;
    const { data } = await d.admin.from("dashboard_sessions").select("id,user_id,expires_at,revoked_at")
      .eq("token_hash", await d.sha256Hex(token)).maybeSingle();
    if (!data || data.revoked_at || data.user_id !== user.id) return null;
    if (new Date(data.expires_at).getTime() <= d.now().getTime()) return null;
    return data as { id: string; expires_at: string };
  }

  async function summary() {
    const [{ data: counts }, s, { data: recent }, { data: activity }] = await Promise.all([
      d.admin.rpc("owner_summary"),
      settings(),
      d.admin.from("app_events").select("id,user_id,created_at,app_devices(device_model)")
        .eq("event_type", "sign_in").order("created_at", { ascending: false }).limit(10),
      d.admin.from("app_events").select("id,event_type,user_id,created_at,app_devices(device_model)")
        .order("created_at", { ascending: false }).limit(10),
    ]);
    const total = Number(counts?.total_accounts ?? 0);
    // Read real synced entitlements from the Neon mirror table (`public.user_entitlements`).
    let proCount: number | null = null;
    let freeCount = total;
    let entitlementBackend = false;
    try {
      const { data: entRows, error: entErr } = await d.admin
        .from("user_entitlements")
        .select("plan_code,status,is_permanent,current_period_end,grace_until");
      if (!entErr && Array.isArray(entRows)) {
        entitlementBackend = true;
        const nowMs = d.now().getTime();
        const activePro = entRows.filter((e: Record<string, unknown>) => {
          if (e.plan_code !== "pro") return false;
          const status = typeof e.status === "string" ? e.status.toLowerCase() : "active";
          if (status === "revoked" || status === "expired") return false;
          if (e.is_permanent === true) return true;
          const endMs = typeof e.current_period_end === "string" ? Date.parse(e.current_period_end) : NaN;
          if (!Number.isFinite(endMs)) return false;
          if (endMs > nowMs) return true;
          if (status === "trialing") return false;
          const graceMs = typeof e.grace_until === "string" ? Date.parse(e.grace_until) : NaN;
          const graceEnd = Number.isFinite(graceMs) && graceMs > endMs ? graceMs : endMs + 72 * 3_600_000;
          return graceEnd > nowMs;
        }).length;
        proCount = activePro;
        freeCount = Math.max(0, total - activePro);
      }
    } catch {
      entitlementBackend = false;
    }
    return {
      counts,
      modes: entitlementBackend
        ? { entitlement_backend: true, free: freeCount, pro: proCount,
            conversion_rate: total > 0 && proCount !== null ? Number(((proCount / total) * 100).toFixed(2)) : 0,
            note: "Synced from Neon JARVIS Pro backend (user_entitlements mirror)." }
        : { entitlement_backend: false, free: total, pro: null, conversion_rate: null,
            note: "Apply user_entitlements mirror migration and configure NEON_BRIDGE_URL to enable live Pro analytics." },
      presence: { currently_connected_available: false,
        note: "No heartbeat/presence mechanism; only last-seen times are available." },
      retention: { ip_days: s.ipRetentionDays, event_days: s.eventRetentionDays },
      recent_signins: recent ?? [],
      recent_activity: activity ?? [],
    };
  }

  async function devices(body: Record<string, unknown>) {
    const { from, to, page, size } = pageParams(body);
    let q = d.admin.from("app_devices").select(
      "id,install_id,user_id,device_model,android_version,app_version,first_seen_at,last_seen_at", { count: "exact" });
    const term = typeof body.search === "string" ? body.search.trim() : "";
    if (term) {
      if (UUID.test(term)) q = q.or(`install_id.eq.${term},user_id.eq.${term}`);
      else if (SAFE_TERM.test(term)) q = q.or(`device_model.ilike.%${term}%,app_version.ilike.%${term}%,android_version.ilike.%${term}%`);
      else return { items: [], total: 0, page, page_size: size };
    }
    const days = Number(body.active_within_days);
    if ([1, 7, 30].includes(days)) {
      q = q.gte("last_seen_at", new Date(d.now().getTime() - days * 86_400_000).toISOString());
    }
    const { data, count } = await q.order("last_seen_at", { ascending: false }).range(from, to);
    const nowMs = d.now().getTime();
    const items = (data ?? []).map((r: Record<string, string>) => ({
      ...r,
      // Only "recently active" can be claimed; there is no presence signal for "online".
      status: nowMs - new Date(r.last_seen_at).getTime() <= 86_400_000 ? "recently_active" : "inactive",
      mode: "free", mode_source: "no_entitlement_backend",
    }));
    return { items, total: count ?? 0, page, page_size: size };
  }

  async function ips(body: Record<string, unknown>) {
    const { from, to, page, size } = pageParams(body);
    let q = d.admin.from("ip_observations").select(
      "id,ip,user_id,device_id,first_seen_at,last_seen_at,request_count,app_devices(install_id,device_model)",
      { count: "exact" });
    const term = typeof body.search === "string" ? body.search.trim() : "";
    if (term) {
      if (UUID.test(term)) q = q.or(`user_id.eq.${term},device_id.eq.${term}`);
      else if (IP_LIKE.test(term) && (term.includes(".") || term.includes(":"))) q = q.eq("ip", term);
      else return { items: [], total: 0, page, page_size: size };
    }
    const { data, count } = await q.order("last_seen_at", { ascending: false }).range(from, to);
    return { items: data ?? [], total: count ?? 0, page, page_size: size,
      note: "IP addresses are observed server-side and are approximate network identifiers, not locations." };
  }


  async function blocks() {
    const { data, count } = await d.admin.from("access_blocks")
      .select("id,block_type,target_value,reason,created_at,created_by", { count: "exact" })
      .order("created_at", { ascending: false }).limit(200);
    if (!data) throw new Error("blocks");
    return { items: data, total: count ?? data.length };
  }

  async function mutateBlock(body: Record<string, unknown>, user: AuthedUser, remove: boolean) {
    const type = typeof body.block_type === "string" ? body.block_type : "";
    const target = typeof body.target_value === "string" ? body.target_value.trim() : "";
    if (!["user", "device", "ip"].includes(type) || target.length < 2 || target.length > 128)
      return json({ error: "bad_request" }, 400);
    if (type === "user" && !UUID.test(target)) return json({ error: "bad_request" }, 400);
    if (type === "device" && !UUID.test(target)) return json({ error: "bad_request" }, 400);
    if (type === "ip" && (!IP_LIKE.test(target) || !(target.includes(".") || target.includes(":"))))
      return json({ error: "bad_request" }, 400);
    if (type === "user" && (target.toLowerCase() === user.id.toLowerCase() || ownerIds()?.includes(target.toLowerCase()))) return json({ error: "protected_owner" }, 403);
    if (remove) {
      const { error } = await d.admin.from("access_blocks").delete()
        .eq("block_type", type).eq("target_value", target);
      if (error) throw new Error("unblock");
    } else {
      const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 240) : "";
      const { error } = await d.admin.from("access_blocks").upsert({
        block_type: type, target_value: target, reason, created_by: user.id
      }, { onConflict: "block_type,target_value" });
      if (error) throw new Error("block");
    }
    return json({ ok: true });
  }

  async function users(body: Record<string, unknown>) {
    const { from, to, page, size } = pageParams(body);
    const { data: devices } = await d.admin.from("app_devices")
      .select("user_id,install_id,device_model,android_version,app_version,last_seen_at")
      .order("last_seen_at", { ascending: false });
    const [{ data: blocks }, { data: ipRows }] = await Promise.all([
      d.admin.from("access_blocks").select("block_type,target_value"),
      d.admin.from("ip_observations").select("user_id,ip"),
    ]);
    const authUsers: Record<string, unknown>[] = [];
    for (let pageNum = 1; pageNum <= 50; pageNum++) {
      const { data: authPage, error } = await d.admin.auth.admin.listUsers({ page: pageNum, perPage: 1000 });
      if (error) throw new Error("users");
      const pageUsers = (authPage?.users ?? []) as Record<string, unknown>[];
      authUsers.push(...pageUsers);
      if (pageUsers.length < 1000) break;
    }
    const deviceRows = devices ?? [];
    const blockRows = blocks ?? [];
    const items = authUsers.map((u: Record<string, unknown>) => {
      const id = String(u.id ?? "");
      const ownDevices = deviceRows.filter((x: Record<string, unknown>) => x.user_id === id);
      const ips = [...new Set((ipRows ?? []).filter((x: Record<string, unknown>) => x.user_id === id).map((x: Record<string, unknown>) => String(x.ip)))];
      return {
        user_id: id, email: typeof u.email === "string" ? u.email : null,
        created_at: u.created_at ?? null, last_sign_in_at: u.last_sign_in_at ?? null,
        devices: ownDevices, ips,
        blocked: blockRows.some((x: Record<string, unknown>) =>
          (x.block_type === "user" && x.target_value === id) ||
          (x.block_type === "device" && ownDevices.some((dev: Record<string, unknown>) => dev.install_id === x.target_value)) ||
          (x.block_type === "ip" && ips.includes(String(x.target_value))))
      };
    });
    const term = typeof body.search === "string" ? body.search.trim().toLowerCase() : "";
    const filtered = term ? items.filter((u: Record<string, unknown>) =>
      String(u.email ?? "").toLowerCase().includes(term) || String(u.user_id).toLowerCase().includes(term)) : items;
    return { items: filtered.slice(from, to + 1), total: filtered.length, page, page_size: size };
  }

  async function trends(body: Record<string, unknown>) {
    const days = [7, 14, 30].includes(Number(body.days)) ? Number(body.days) : 14;
    const { data, error } = await d.admin.rpc("owner_trends", { p_days: days });
    if (error || !data) throw new Error("trends");
    return data;
  }

  async function events(body: Record<string, unknown>) {
    const { from, to, page, size } = pageParams(body);
    let q = d.admin.from("app_events").select("id,event_type,user_id,created_at,app_devices(device_model)",
      { count: "exact" });
    if (body.event_type === "sign_in" || body.event_type === "app_open") q = q.eq("event_type", body.event_type);
    const { data, count } = await q.order("created_at", { ascending: false }).range(from, to);
    return { items: data ?? [], total: count ?? 0, page, page_size: size };
  }

  async function commIntelligence() {
    const baseFlags = {
      gemini_live_configured: Boolean(d.env("GEMINI_API_KEY")?.trim()),
      secrets_encryption_configured: Boolean(d.env("JCIE_MASTER_KEY")?.trim()),
      voip_signaling_configured: Boolean(d.env("VOIP_SIGNALING_URL")?.trim()),
    };
    const { data, error } = await d.admin.rpc("jcie_dashboard_summary");
    if (error) {
      const code = String((error as { code?: string }).code ?? "");
      const msg = String((error as { message?: string }).message ?? "");
      const missingRpc = code === "PGRST202" || code === "42883" || msg.includes("jcie_dashboard_summary");
      return {
        available: false,
        error_kind: missingRpc ? "migration_missing" : "db_error",
        note: missingRpc
          ? "JCIE migration (20261228000000_jcie_core.sql) is not applied yet."
          : "Unable to query JCIE summary from database.",
        ...baseFlags,
      };
    }
    if (!data) {
      return {
        available: false,
        error_kind: "empty_response",
        note: "JCIE summary returned no data.",
        ...baseFlags,
      };
    }
    return {
      available: true,
      ...baseFlags,
      ...data,
    };
  }

  async function jciePause(body: Record<string, unknown>, actor: AuthedUser) {
    const paused = body.paused !== false;
    const reason = typeof body.reason === "string" && body.reason.trim()
      ? body.reason.trim().slice(0, 120)
      : (paused ? "owner_emergency_pause" : "owner_resumed");
    const rawUserId = typeof body.user_id === "string" ? body.user_id.trim() : "";
    const isGlobal = body.scope === "global";

    if (rawUserId && !UUID.test(rawUserId)) {
      return json({ error: "bad_request", message: "Invalid user_id UUID." }, 400);
    }
    if (!rawUserId && !isGlobal) {
      return json({ error: "bad_request", message: "Specify a valid user_id or explicit scope: \"global\"." }, 400);
    }
    if (!rawUserId && isGlobal && body.confirm_global !== true) {
      return json({ error: "confirmation_required", message: "Global action requires confirm_global: true." }, 400);
    }

    if (rawUserId) {
      const { data: updated, error } = await d.admin.from("jcie_accounts")
        .update({ automation_paused: paused, pause_reason: reason, updated_at: d.now().toISOString() })
        .eq("user_id", rawUserId)
        .select("user_id");
      if (error) return json({ error: "server_error" }, 500);
      await d.admin.from("jcie_audit_logs").insert({
        user_id: rawUserId,
        actor_type: "owner",
        action: paused ? "owner_emergency_pause" : "owner_resume",
        outcome: "ok",
        severity: paused ? "warning" : "info",
        summary: paused ? `Owner paused automation (${reason})` : "Owner resumed automation",
      });
      return json({ ok: true, paused, affected_accounts: Array.isArray(updated) ? updated.length : 0 });
    }

    // Global pause affects all existing accounts.
    // Global resume only clears accounts that were paused by owner_emergency_pause (never overrides user pauses or initial_setup).
    let q = d.admin.from("jcie_accounts").update({
      automation_paused: paused,
      pause_reason: reason,
      updated_at: d.now().toISOString(),
    });
    if (paused) {
      q = q.neq("user_id", "00000000-0000-0000-0000-000000000000");
    } else {
      q = q.eq("automation_paused", true).like("pause_reason", "owner_%");
    }
    const { data: affected, error } = await q.select("user_id");
    if (error) return json({ error: "server_error" }, 500);

    const rows = Array.isArray(affected) ? affected : [];
    const auditEntries = rows.length > 0
      ? rows.slice(0, 100).map((r: { user_id: string }) => ({
          user_id: r.user_id,
          actor_type: "owner",
          action: paused ? "owner_global_emergency_pause" : "owner_global_resume",
          outcome: "ok",
          severity: paused ? "warning" : "info",
          summary: paused ? `Owner globally paused automation (${reason})` : "Owner cleared owner-initiated global pause",
        }))
      : [{
          user_id: actor.id,
          actor_type: "owner",
          action: paused ? "owner_global_emergency_pause" : "owner_global_resume",
          outcome: "ok",
          severity: "warning",
          summary: "Owner global pause/resume ran (0 matching accounts)",
        }];
    await d.admin.from("jcie_audit_logs").insert(auditEntries);
    return json({ ok: true, paused, scope: "global", affected_accounts: rows.length });
  }

  async function jcieDisconnect(body: Record<string, unknown>, actor: AuthedUser) {
    const connectorId = typeof body.connector_id === "string" ? body.connector_id.trim() : "";
    if (!UUID.test(connectorId)) return json({ error: "bad_request" }, 400);
    const { data: conn, error: findErr } = await d.admin.from("jcie_connectors")
      .select("id, user_id, provider_type")
      .eq("id", connectorId)
      .maybeSingle();
    if (findErr) return json({ error: "server_error" }, 500);
    if (!conn) return json({ error: "not_found" }, 404);

    const { error: delErr } = await d.admin.from("jcie_encrypted_secrets").delete().eq("connector_id", connectorId);
    if (delErr) return json({ error: "server_error" }, 500);
    const { error: updErr } = await d.admin.from("jcie_connectors").update({
      status: "revoked",
      health_status: "unknown",
      revoked_at: d.now().toISOString(),
      metadata: {},
      updated_at: d.now().toISOString(),
    }).eq("id", connectorId);
    if (updErr) return json({ error: "server_error" }, 500);
    await d.admin.from("jcie_events")
      .update({ status: "skipped", note: "owner_revoked", transient_payload: null, processed_at: d.now().toISOString() })
      .eq("connector_id", connectorId)
      .in("status", ["pending", "retry_scheduled"]);
    await d.admin.from("jcie_audit_logs").insert({
      user_id: conn.user_id ?? actor.id,
      connector_id: connectorId,
      actor_type: "owner",
      action: "owner_connector_revoke",
      outcome: "ok",
      severity: "security",
      summary: `Owner revoked connector ${conn.provider_type}`,
    });
    return json({ ok: true, revoked: connectorId });
  }

  return async (req: Request): Promise<Response> => {
    if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
    try {
      const user = await d.authenticate(req);
      if (!user) return json({ error: "unauthorized" }, 401);

      let body: Record<string, unknown>;
      try { body = await req.json(); } catch { return json({ error: "bad_request" }, 400); }

      if (body.action === "verify") return await verify(req, user, body);

      const session = await requireSession(req, user);
      if (!session) return json({ error: "session_invalid", message: "Dashboard session is not valid." }, 401);

      switch (body.action) {
        case "summary": return json(await summary());
        case "devices": return json(await devices(body));
        case "ips": return json(await ips(body));
        case "events": return json(await events(body));
        case "blocks": return json(await blocks());
        case "block": return await mutateBlock(body, user, false);
        case "unblock": return await mutateBlock(body, user, true);
        case "users": return json(await users(body));
        case "trends": return json(await trends(body));
        case "comm_intelligence": return json(await commIntelligence());
        case "jcie_pause": return await jciePause(body, user);
        case "jcie_disconnect": return await jcieDisconnect(body, user);
        case "logout":
          await d.admin.from("dashboard_sessions").update({ revoked_at: d.now().toISOString() }).eq("id", session.id);
          return json({ ok: true });
        default: return json({ error: "bad_request" }, 400);
      }
    } catch (_e) {
      // Deliberately no logging of request content.
      return json({ error: "server_error" }, 500);
    }
  };
}

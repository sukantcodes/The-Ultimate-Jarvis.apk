// Run with: node --experimental-strip-types --test handler.test.ts   (Node 22+)
// Exercises the authorization logic against an in-memory fake of the database.
import test from "node:test";
import assert from "node:assert/strict";
import { createHash, randomBytes } from "node:crypto";
import { createHandler } from "./handler.ts";

const USER = "11111111-1111-4111-8111-111111111111";
const OTHER = "22222222-2222-4222-8222-222222222222";
const TEST_PASSWORD = "unit-test-only-password"; // throwaway value, unrelated to the real owner password

function fakeDb(clock: { t: number }) {
  const sessions: Record<string, any>[] = [];
  const attempts = new Map<string, { n: number; lockedUntil: number }>();
  const settings = { session_ttl_seconds: 900, max_failed_attempts: 3, lockout_seconds: 600 };
  const chain = (table: string) => {
    const f: Record<string, unknown> = {};
    let op = "select"; let patch: any = null; let hashEq: string | null = null; let idEq: string | null = null;
    const self: any = {
      select: () => self, order: () => self, limit: () => self, range: () => self, or: () => self, gte: () => self,
      insert: (row: any) => { op = "insert"; if (table === "dashboard_sessions") sessions.push({ id: String(sessions.length + 1), revoked_at: null, ...row }); return Promise.resolve({ error: null }); },
      update: (p: any) => { op = "update"; patch = p; return self; },
      eq: (col: string, v: any) => { if (col === "token_hash") hashEq = v; if (col === "id") idEq = v; return self; },
      single: () => Promise.resolve({ data: table === "owner_settings" ? settings : null }),
      maybeSingle: () => Promise.resolve({ data: sessions.find((s) => s.token_hash === hashEq) ?? null }),
      then: (res: any) => {
        if (op === "update" && table === "dashboard_sessions") { const s = sessions.find((x) => x.id === idEq); if (s) Object.assign(s, patch); }
        return Promise.resolve({ data: [], count: 0, error: null }).then(res);
      },
    };
    void f; return self;
  };
  const rpc = (name: string, a: any) => {
    if (name === "owner_locked_until") {
      const until = Math.max(0, ...a.p_keys.map((k: string) => attempts.get(k)?.lockedUntil ?? 0));
      return Promise.resolve({ data: until > clock.t ? new Date(until).toISOString() : null });
    }
    if (name === "register_owner_failure") {
      for (const k of a.p_keys) {
        const cur = attempts.get(k) ?? { n: 0, lockedUntil: 0 }; cur.n++;
        if (cur.n >= a.p_max) cur.lockedUntil = clock.t + a.p_lockout_seconds * 1000;
        attempts.set(k, cur);
      }
      return Promise.resolve({ data: null });
    }
    if (name === "clear_owner_failures") { attempts.delete(a.p_key); return Promise.resolve({ data: null }); }
    if (name === "owner_summary") return Promise.resolve({ data: { total_accounts: 4 } });
    if (name === "owner_trends") return Promise.resolve({ data: { days: a.p_days, daily: [] } });
    return Promise.resolve({ data: null });
  };
  return { from: chain, rpc, sessions };
}

function setup(env: Record<string, string | undefined> = { OWNER_PASSWORD_HASH: "hash-of-test" }) {
  const clock = { t: Date.parse("2026-11-04T10:00:00Z") };
  const db = fakeDb(clock);
  let authedUser: string | null = USER;
  const handler = createHandler({
    env: (n) => env[n], admin: db,
    authenticate: async () => (authedUser ? { id: authedUser } : null),
    clientIp: () => "203.0.113.9",
    verifyPassword: async (p) => p === TEST_PASSWORD,
    randomToken: () => randomBytes(32).toString("base64url"),
    sha256Hex: async (v) => createHash("sha256").update(v).digest("hex"),
    now: () => new Date(clock.t),
  });
  const call = (body: unknown, headers: Record<string, string> = {}) =>
    handler(new Request("https://x/f", { method: "POST", headers, body: JSON.stringify(body) }));
  return { call, clock, db, setUser: (u: string | null) => { authedUser = u; } };
}

test("no signed-in user -> 401 for every action", async () => {
  const t = setup(); t.setUser(null);
  for (const action of ["verify", "summary", "trends", "devices", "ips", "events", "logout"]) {
    assert.equal((await t.call({ action, password: TEST_PASSWORD })).status, 401);
  }
});

test("analytics without a dashboard session are refused", async () => {
  const t = setup();
  for (const action of ["summary", "trends", "devices", "ips", "events"]) {
    const r = await t.call({ action });
    assert.equal(r.status, 401); assert.equal((await r.json()).error, "session_invalid");
  }
  assert.equal((await t.call({ action: "summary" }, { "x-dashboard-session": "x".repeat(43) })).status, 401);
});

test("wrong password -> generic 401 with no hint, never leaks the secret", async () => {
  const t = setup();
  const r = await t.call({ action: "verify", password: "nope" });
  const text = await r.text();
  assert.equal(r.status, 401);
  assert.ok(!text.includes("hash-of-test") && !text.includes(TEST_PASSWORD));
});

test("unconfigured backend fails closed", async () => {
  const t = setup({});
  assert.equal((await t.call({ action: "verify", password: TEST_PASSWORD })).status, 503);
});

test("lockout after repeated failures, even for the correct password", async () => {
  const t = setup();
  for (let i = 0; i < 3; i++) assert.equal((await t.call({ action: "verify", password: "bad" })).status, 401);
  const locked = await t.call({ action: "verify", password: TEST_PASSWORD });
  assert.equal(locked.status, 429);
  t.clock.t += 601_000;
  assert.equal((await t.call({ action: "verify", password: TEST_PASSWORD })).status, 200);
});

test("correct password issues a session that opens the dashboard, then expires and can be revoked", async () => {
  const t = setup();
  const v = await t.call({ action: "verify", password: TEST_PASSWORD });
  assert.equal(v.status, 200);
  const { token } = await v.json();
  const h = { "x-dashboard-session": token };
  const s = await t.call({ action: "summary" }, h);
  assert.equal(s.status, 200);
  assert.equal((await s.json()).counts.total_accounts, 4);

  const tr = await t.call({ action: "trends", days: 30 }, h);
  assert.equal(tr.status, 200); assert.equal((await tr.json()).days, 30);
  assert.equal((await (await t.call({ action: "trends", days: 999 }, h)).json()).days, 14); // clamps to a known window
  t.clock.t += 899_000; assert.equal((await t.call({ action: "devices" }, h)).status, 200);
  t.clock.t += 2_000;   assert.equal((await t.call({ action: "devices" }, h)).status, 401); // expired

  const t2 = setup(); const tok = (await (await t2.call({ action: "verify", password: TEST_PASSWORD })).json()).token;
  assert.equal((await t2.call({ action: "logout" }, { "x-dashboard-session": tok })).status, 200);
  assert.equal((await t2.call({ action: "summary" }, { "x-dashboard-session": tok })).status, 401); // revoked
});

test("a session token is bound to the user who verified", async () => {
  const t = setup();
  const { token } = await (await t.call({ action: "verify", password: TEST_PASSWORD })).json();
  t.setUser(OTHER);
  assert.equal((await t.call({ action: "summary" }, { "x-dashboard-session": token })).status, 401);
});

test("OWNER_USER_IDS restricts who may verify", async () => {
  const t = setup({ OWNER_PASSWORD_HASH: "h", OWNER_USER_IDS: OTHER });
  assert.equal((await t.call({ action: "verify", password: TEST_PASSWORD })).status, 401);
  t.setUser(OTHER);
  assert.equal((await t.call({ action: "verify", password: TEST_PASSWORD })).status, 200);
});

function setupJcie(opts: { rpcError?: { code?: string; message?: string }; env?: Record<string, string | undefined> } = {}) {
  const clock = { t: Date.parse("2026-12-28T10:00:00Z") };
  const sessions: Record<string, any>[] = [];
  const attempts = new Map<string, { n: number; lockedUntil: number }>();
  const accounts = [
    { user_id: USER, automation_paused: false, pause_reason: "active", updated_at: "" },
    { user_id: OTHER, automation_paused: true, pause_reason: "user_manual_pause", updated_at: "" },
    { user_id: "33333333-3333-4333-8333-333333333333", automation_paused: true, pause_reason: "initial_setup", updated_at: "" },
    { user_id: "44444444-4444-4444-8444-444444444444", automation_paused: true, pause_reason: "owner_emergency_pause", updated_at: "" },
  ];
  const connectors = [
    { id: "55555555-5555-4555-8555-555555555555", user_id: USER, provider_type: "whatsapp_mcp_bridge", status: "connected", health_status: "healthy", metadata: { x: 1 } },
  ];
  const secrets = [{ id: "s1", connector_id: "55555555-5555-4555-8555-555555555555" }];
  const events = [
    { id: "e1", connector_id: "55555555-5555-4555-8555-555555555555", status: "pending", transient_payload: { body: "hi" }, note: null, processed_at: null },
    { id: "e2", connector_id: "55555555-5555-4555-8555-555555555555", status: "completed", transient_payload: null, note: null, processed_at: "2026-12-28T09:00:00Z" },
  ];
  const auditLogs: any[] = [];
  const settings = { session_ttl_seconds: 900, max_failed_attempts: 3, lockout_seconds: 600 };

  const db = {
    from: (table: string) => {
      let op = "select";
      let patch: any = null;
      const eqs: [string, any][] = [];
      const neqs: [string, any][] = [];
      const likes: [string, string][] = [];
      const ins: [string, any[]][] = [];
      const matches = (row: any) =>
        eqs.every(([c, v]) => row[c] === v) &&
        neqs.every(([c, v]) => row[c] !== v) &&
        likes.every(([c, pat]) => {
          const prefix = pat.endsWith("%") ? pat.slice(0, -1) : pat;
          return typeof row[c] === "string" && (pat.endsWith("%") ? row[c].startsWith(prefix) : row[c] === pat);
        }) &&
        ins.every(([c, vals]) => vals.includes(row[c]));
      const tableRows = (): any[] => {
        if (table === "jcie_accounts") return accounts;
        if (table === "jcie_connectors") return connectors;
        if (table === "jcie_encrypted_secrets") return secrets;
        if (table === "jcie_events") return events;
        if (table === "dashboard_sessions") return sessions;
        return [];
      };
      const exec = () => {
        if (op === "update") {
          const hit = tableRows().filter(matches);
          for (const r of hit) Object.assign(r, patch);
          return { data: hit.map((r) => ({ ...r })), error: null };
        }
        if (op === "delete") {
          const rows = tableRows();
          for (let i = rows.length - 1; i >= 0; i--) {
            if (matches(rows[i])) rows.splice(i, 1);
          }
          return { data: [], error: null };
        }
        const hit = tableRows().filter(matches);
        return { data: hit, count: hit.length, error: null };
      };
      const self: any = {
        select: () => self,
        order: () => self,
        limit: () => self,
        range: () => self,
        or: () => self,
        gte: () => self,
        eq: (c: string, v: any) => { eqs.push([c, v]); return self; },
        neq: (c: string, v: any) => { neqs.push([c, v]); return self; },
        like: (c: string, v: string) => { likes.push([c, v]); return self; },
        in: (c: string, v: any[]) => { ins.push([c, v]); return self; },
        insert: (row: any) => {
          if (table === "dashboard_sessions") sessions.push({ id: String(sessions.length + 1), revoked_at: null, ...row });
          if (table === "jcie_audit_logs") auditLogs.push(...(Array.isArray(row) ? row : [row]));
          return Promise.resolve({ error: null });
        },
        update: (p: any) => { op = "update"; patch = p; return self; },
        delete: () => { op = "delete"; return self; },
        single: () => Promise.resolve({ data: table === "owner_settings" ? settings : null }),
        maybeSingle: () => {
          const res = exec();
          return Promise.resolve({ data: res.data[0] ?? null, error: null });
        },
        then: (res: any) => Promise.resolve(exec()).then(res),
      };
      return self;
    },
    rpc: (name: string, a: any) => {
      if (name === "owner_locked_until") return Promise.resolve({ data: null });
      if (name === "register_owner_failure") return Promise.resolve({ data: null });
      if (name === "clear_owner_failures") return Promise.resolve({ data: null });
      if (name === "jcie_dashboard_summary") {
        if (opts.rpcError) return Promise.resolve({ data: null, error: opts.rpcError });
        return Promise.resolve({
          data: {
            accounts: { total: 4, paused: 3, autonomous_authorized: 1 },
            queue: { pending: 1, processing: 0, retry_scheduled: 0, dead_letter: 0, completed_24h: 1 },
            active_mcp_tokens_count: 2,
          },
          error: null,
        });
      }
      void a;
      return Promise.resolve({ data: null, error: null });
    },
  };

  const env = { OWNER_PASSWORD_HASH: "h", GEMINI_API_KEY: "test-key", JCIE_MASTER_KEY: "test-mk", ...opts.env };
  const handler = createHandler({
    env: (n) => env[n],
    admin: db,
    authenticate: async () => ({ id: USER }),
    clientIp: () => "203.0.113.10",
    verifyPassword: async (p) => p === TEST_PASSWORD,
    randomToken: () => randomBytes(32).toString("base64url"),
    sha256Hex: async (v) => createHash("sha256").update(v).digest("hex"),
    now: () => new Date(clock.t),
  });
  const call = (body: unknown, headers: Record<string, string> = {}) =>
    handler(new Request("https://x/f", { method: "POST", headers, body: JSON.stringify(body) }));
  const login = async () => {
    const { token } = await (await call({ action: "verify", password: TEST_PASSWORD })).json();
    return { "x-dashboard-session": token };
  };
  return { call, login, accounts, connectors, secrets, events, auditLogs, attempts };
}

test("comm_intelligence reports migration_missing vs db_error vs live flags", async () => {
  const missing = setupJcie({ rpcError: { code: "PGRST202", message: "Could not find function jcie_dashboard_summary" } });
  const h1 = await missing.login();
  const r1 = await (await missing.call({ action: "comm_intelligence" }, h1)).json();
  assert.equal(r1.available, false);
  assert.equal(r1.error_kind, "migration_missing");
  assert.equal(r1.gemini_live_configured, true);
  assert.equal(r1.voip_signaling_configured, false);

  const dbErr = setupJcie({ rpcError: { code: "08006", message: "connection failure" } });
  const h2 = await dbErr.login();
  const r2 = await (await dbErr.call({ action: "comm_intelligence" }, h2)).json();
  assert.equal(r2.available, false);
  assert.equal(r2.error_kind, "db_error");

  const ok = setupJcie({ env: { VOIP_SIGNALING_URL: "wss://sig.example.com" } });
  const h3 = await ok.login();
  const r3 = await (await ok.call({ action: "comm_intelligence" }, h3)).json();
  assert.equal(r3.available, true);
  assert.equal(r3.voip_signaling_configured, true);
  assert.equal(r3.active_mcp_tokens_count, 2);
});

test("jcie_pause validates scope, requires confirm_global, and preserves user pauses on global resume", async () => {
  const t = setupJcie();
  const h = await t.login();

  assert.equal((await t.call({ action: "jcie_pause", paused: true }, h)).status, 400);
  assert.equal((await t.call({ action: "jcie_pause", paused: true, user_id: "not-a-uuid" }, h)).status, 400);
  assert.equal((await t.call({ action: "jcie_pause", paused: true, scope: "global" }, h)).status, 400);

  // Global resume clears ONLY owner_% pause_reason (account 4), preserving user_manual_pause & initial_setup
  const resume = await t.call({ action: "jcie_pause", paused: false, scope: "global", confirm_global: true, reason: "owner_resume_test" }, h);
  assert.equal(resume.status, 200);
  const resumeJson = await resume.json();
  assert.equal(resumeJson.affected_accounts, 1);
  assert.equal(t.accounts[1].automation_paused, true);
  assert.equal(t.accounts[2].automation_paused, true);
  assert.equal(t.accounts[3].automation_paused, false);

  // Global pause pauses all 4 accounts
  const pause = await t.call({ action: "jcie_pause", paused: true, scope: "global", confirm_global: true, reason: "owner_incident" }, h);
  assert.equal(pause.status, 200);
  assert.equal((await pause.json()).affected_accounts, 4);
  assert.ok(t.accounts.every((a) => a.automation_paused === true));
  assert.ok(t.auditLogs.length >= 5);
});

test("jcie_disconnect deletes secrets, revokes connector, and cancels pending events", async () => {
  const t = setupJcie();
  const h = await t.login();
  assert.equal((await t.call({ action: "jcie_disconnect", connector_id: "bad-id" }, h)).status, 400);
  assert.equal((await t.call({ action: "jcie_disconnect", connector_id: "99999999-9999-4999-8999-999999999999" }, h)).status, 404);

  const r = await t.call({ action: "jcie_disconnect", connector_id: "55555555-5555-4555-8555-555555555555" }, h);
  assert.equal(r.status, 200);
  assert.equal(t.secrets.length, 0);
  assert.equal(t.connectors[0].status, "revoked");
  assert.deepEqual(t.connectors[0].metadata, {});
  assert.equal(t.events[0].status, "skipped");
  assert.equal(t.events[0].transient_payload, null);
  assert.equal(t.events[1].status, "completed");
  assert.equal(t.auditLogs.at(-1).severity, "security");
});


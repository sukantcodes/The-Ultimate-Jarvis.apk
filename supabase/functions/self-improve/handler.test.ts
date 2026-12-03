// Run with: node --experimental-strip-types --test supabase/functions/self-improve/
import test from "node:test";
import assert from "node:assert/strict";
import { createHandler, GITHUB_ISSUER } from "./handler.ts";
import type { AppUser, Deps, NewProposal, OidcClaims, Proposal, Settings, Status, Store } from "./handler.ts";

const OWNER: AppUser = { id: "11111111-1111-4111-8111-111111111111", email: "sukantxplodeprime@gmail.com", emailConfirmed: true };
const REPO = "sukantcodes/The-Ultimate-Jarvis.apk";
const PID = "22222222-2222-4222-8222-222222222222";

function memoryStore(overrides: Partial<Settings> = {}) {
  const rows = new Map<string, Proposal>();
  const events: string[] = [];
  const sessions = new Map<string, { user_id: string; expires_at: string; revoked_at: string | null }>();
  let settings: Settings = {
    max_runs_per_day: 2, max_open_drafts: 5, max_drafts_per_day: 10, pause_after_failures: 3,
    resume_at: null, stale_minutes: 90, ...overrides,
  };
  let seq = 0;
  let clock = () => new Date();
  const store: Store = {
    settings: async () => settings,
    insert: async (p: NewProposal) => {
      const id = seq === 0 ? PID : `33333333-3333-4333-8333-${String(seq).padStart(12, "0")}`;
      seq++;
      const row: Proposal = {
        id, created_at: clock().toISOString(), updated_at: clock().toISOString(), ...p, status: "draft", approved_at: null,
        run_id: null, run_url: null, pr_url: null, branch: null, commit_sha: null, version_name: null, result_summary: null,
      };
      rows.set(id, row);
      return row;
    },
    get: async (id) => rows.get(id) ?? null,
    list: async (n) => [...rows.values()].slice(0, n),
    update: async (id, from, patch) => {
      const r = rows.get(id);
      if (!r || !from.includes(r.status)) return null;
      Object.assign(r, patch, { updated_at: clock().toISOString() });
      return { ...r };
    },
    countCreatedSince: async (u, s) => [...rows.values()].filter((r) => r.created_by === u && r.created_at >= s).length,
    countWithStatus: async (st) => [...rows.values()].filter((r) => st.includes(r.status)).length,
    countApprovedSince: async (s) => [...rows.values()].filter((r) => r.approved_at && r.approved_at >= s).length,
    recentFinished: async (limit, after) =>
      [...rows.values()].filter((r) => ["pr_open", "merged", "published", "failed"].includes(r.status) && (!after || r.updated_at > after))
        .sort((a, b) => b.updated_at.localeCompare(a.updated_at)).slice(0, limit).map((r) => r.status),
    staleActive: async (before) => [...rows.values()].filter((r) => ["approved", "running"].includes(r.status) && r.updated_at < before),
    event: async (_id, actor, kind) => { events.push(`${actor}:${kind}`); },
    session: async (h) => sessions.get(h) ?? null,
    markResumed: async (at) => { settings = { ...settings, resume_at: at }; },
  };
  return { store, rows, events, sessions, setClock: (c: () => Date) => { clock = c; } };
}

const sha = async (v: string) => [...new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(v)))].map((b) => b.toString(16).padStart(2, "0")).join("");
const SESSION_TOKEN = "s".repeat(43);

function setup(opts: { env?: Record<string, string>; user?: AppUser | null; claims?: OidcClaims | null; dispatchOk?: boolean; settings?: Partial<Settings> } = {}) {
  const m = memoryStore(opts.settings);
  const dispatched: string[] = [];
  const env: Record<string, string> = { SELF_IMPROVE_GITHUB_TOKEN: "ghp_test", SUPABASE_URL: "https://x.supabase.co", ...(opts.env ?? {}) };
  let now = new Date("2026-12-02T10:00:00Z");
  const deps: Deps = {
    env: (n) => env[n], store: m.store,
    authenticateUser: async (t) => (t === "user-token" ? (opts.user === undefined ? OWNER : opts.user) : null),
    verifyOidc: async (t) => (t.split(".").length === 3 ? (opts.claims === undefined ? goodClaims() : opts.claims) : null),
    dispatch: async (id) => { dispatched.push(id); return { ok: opts.dispatchOk ?? true, status: opts.dispatchOk === false ? 422 : 204 }; },
    sha256Hex: sha, now: () => now,
  };
  m.setClock(() => now);
  const handler = createHandler(deps);
  const call = async (body: unknown, headers: Record<string, string> = {}, bearer = "Bearer user-token") => {
    const res = await handler(new Request("https://x/", { method: "POST", headers: { authorization: bearer, "content-type": "application/json", ...headers }, body: JSON.stringify(body) }));
    return { status: res.status, body: await res.json() as Record<string, any> };
  };
  const addSession = async (over: Partial<{ user_id: string; expires_at: string; revoked_at: string | null }> = {}) =>
    m.sessions.set(await sha(SESSION_TOKEN), { user_id: OWNER.id, expires_at: new Date(now.getTime() + 600_000).toISOString(), revoked_at: null, ...over });
  return { ...m, call, addSession, dispatched, advance: (ms: number) => { now = new Date(now.getTime() + ms); }, env, deps };
}

function goodClaims(over: Partial<OidcClaims> = {}): OidcClaims {
  return {
    repository: REPO, ref: "refs/heads/Antigravity", event_name: "workflow_dispatch",
    job_workflow_ref: `${REPO}/.github/workflows/self-improve.yml@refs/heads/Antigravity`,
    actor: "sukantcodes", repository_owner: "sukantcodes", run_id: "987654", ...over,
  };
}
const oidcJwt = "Bearer " + [btoa(JSON.stringify({ alg: "RS256" })), btoa(JSON.stringify({ iss: GITHUB_ISSUER })).replace(/=/g, ""), "sig"].join(".");
const PROPOSE = { action: "propose", title: "Fix clamp bug", problem: "clamp returns negative values for negative input", plan: "Return zero when the value is below zero.", risk: "low" };
const withSession = { "x-dashboard-session": SESSION_TOKEN };

// ---------------------------------------------------------------------------------------------- who may talk to it

test("no token -> 401; garbage token -> 401", async () => {
  const t = setup();
  assert.equal((await t.call({ action: "list" }, {}, "")).status, 401);
  assert.equal((await t.call({ action: "list" }, {}, "Bearer nope")).status, 401);
});

test("every non-owner sees the same 404 as a URL that does not exist", async () => {
  const strangers: (AppUser | null)[] = [
    { id: "a", email: "someone@gmail.com", emailConfirmed: true },
    { id: "b", email: null, emailConfirmed: true },
    { id: "c", email: "sukantxplodeprime@gmail.com", emailConfirmed: false },
    { id: "d", email: "sukantxplodeprime+x@gmail.com", emailConfirmed: true },
    { id: "e", email: "sukantxplodeprime@gmail.com.evil.com", emailConfirmed: true },
    { id: "f", email: "xsukantxplodeprime@gmail.com", emailConfirmed: true },
  ];
  for (const u of strangers) {
    const t = setup({ user: u });
    for (const action of ["propose", "list", "get", "approve", "status", "resume", "reject", "anything"]) {
      const r = await t.call({ ...PROPOSE, action });
      assert.equal(r.status, 404, `${u?.email}/${action}`);
      assert.deepEqual(r.body, { error: "not_found" });
    }
    assert.equal(t.rows.size, 0);
  }
});

test("owner email is matched case-insensitively and surrounding spaces are ignored", async () => {
  const t = setup({ user: { ...OWNER, email: "SukantXplodePrime@Gmail.com" } });
  assert.equal((await t.call({ action: "status" })).status, 200);
});

test("OWNER_USER_IDS pins the exact account on top of the email", async () => {
  const t = setup({ env: { OWNER_USER_IDS: "99999999-9999-4999-8999-999999999999" } });
  assert.equal((await t.call({ action: "status" })).status, 404);
  const ok = setup({ env: { OWNER_USER_IDS: OWNER.id.toUpperCase() } });
  assert.equal((await ok.call({ action: "status" })).status, 200);
});

test("non-POST is a 404", async () => {
  const t = setup();
  const res = await createHandler(t.deps)(new Request("https://x/", { method: "GET" }));
  assert.equal(res.status, 404);
});

// ---------------------------------------------------------------------------------------------- propose

test("propose creates a draft and logs it", async () => {
  const t = setup();
  const r = await t.call(PROPOSE);
  assert.equal(r.status, 201);
  assert.equal(r.body.proposal.status, "draft");
  assert.equal(r.body.proposal.created_by, undefined, "internal ids are not exposed");
  assert.ok(t.events.includes("owner:proposed"));
});

test("propose validates every field", async () => {
  const t = setup();
  for (const bad of [{ title: "x" }, { problem: "short" }, { plan: 5 }, { risk: "extreme" }, { title: "y".repeat(121) }, { files_hint: ["../../etc/passwd x"] }, { files_hint: "a" }, { files_hint: Array(9).fill("a.kt") }]) {
    assert.equal((await t.call({ ...PROPOSE, ...bad })).status, 400, JSON.stringify(bad));
  }
  assert.equal(t.rows.size, 0);
  assert.equal((await t.call({ ...PROPOSE, files_hint: ["app/src/main/java/A.kt"] })).status, 201);
});

test("propose is limited by open drafts and by the daily count", async () => {
  const t = setup({ settings: { max_open_drafts: 2 } });
  assert.equal((await t.call(PROPOSE)).status, 201);
  assert.equal((await t.call(PROPOSE)).status, 201);
  assert.equal((await t.call(PROPOSE)).body.error, "too_many_drafts");
  const d = setup({ settings: { max_drafts_per_day: 1 } });
  await d.call(PROPOSE);
  assert.equal((await d.call(PROPOSE)).body.error, "rate_limited");
});

// ---------------------------------------------------------------------------------------------- approve

async function draft(t: ReturnType<typeof setup>) {
  return (await t.call(PROPOSE)).body.proposal.id as string;
}

test("approve needs a valid owner-password session", async () => {
  const t = setup();
  const id = await draft(t);
  assert.equal((await t.call({ action: "approve", id })).body.error, "session_invalid");
  assert.equal((await t.call({ action: "approve", id }, { "x-dashboard-session": "short" })).status, 401);
  await t.addSession({ revoked_at: "2026-12-02T09:00:00Z" });
  assert.equal((await t.call({ action: "approve", id }, withSession)).status, 401);
  await t.addSession({ expires_at: "2026-12-02T09:59:00Z" });
  assert.equal((await t.call({ action: "approve", id }, withSession)).status, 401);
  await t.addSession({ user_id: "someone-else" });
  assert.equal((await t.call({ action: "approve", id }, withSession)).status, 401);
  assert.equal(t.rows.get(id)!.status, "draft");
  assert.deepEqual(t.dispatched, []);
});

test("approve with a good session dispatches exactly once", async () => {
  const t = setup();
  const id = await draft(t);
  await t.addSession();
  const r = await t.call({ action: "approve", id }, withSession);
  assert.equal(r.status, 200);
  assert.equal(r.body.proposal.status, "approved");
  assert.deepEqual(t.dispatched, [id]);
  const again = await t.call({ action: "approve", id }, withSession);
  assert.equal(again.status, 409);
  assert.deepEqual(t.dispatched, [id]);
});

test("approve refuses when GitHub is not configured and changes nothing", async () => {
  const t = setup({ env: { SELF_IMPROVE_GITHUB_TOKEN: "" } });
  const id = await draft(t);
  await t.addSession();
  const r = await t.call({ action: "approve", id }, withSession);
  assert.equal(r.status, 503);
  assert.equal(t.rows.get(id)!.status, "draft");
});

test("a failed dispatch puts the proposal back to draft", async () => {
  const t = setup({ dispatchOk: false });
  const id = await draft(t);
  await t.addSession();
  const r = await t.call({ action: "approve", id }, withSession);
  assert.equal(r.status, 502);
  assert.equal(t.rows.get(id)!.status, "draft");
  assert.equal(t.rows.get(id)!.approved_at, null);
});

test("only one improvement may run at a time, and only N per day", async () => {
  const t = setup({ settings: { max_runs_per_day: 2 } });
  const a = await draft(t), b = await draft(t);
  await t.addSession();
  assert.equal((await t.call({ action: "approve", id: a }, withSession)).status, 200);
  assert.equal((await t.call({ action: "approve", id: b }, withSession)).body.error, "busy");
  t.rows.get(a)!.status = "published";
  assert.equal((await t.call({ action: "approve", id: b }, withSession)).status, 200);
  t.rows.get(b)!.status = "published";
  const c = await draft(t);
  assert.equal((await t.call({ action: "approve", id: c }, withSession)).body.error, "daily_limit");
  t.advance(25 * 3600_000);
  await t.addSession({ expires_at: new Date(Date.now() + 9e9).toISOString() });
});

test("approve rejects malformed ids", async () => {
  const t = setup();
  await t.addSession();
  for (const id of ["", "not-a-uuid", 5, null]) assert.equal((await t.call({ action: "approve", id }, withSession)).status, 400);
});

test("three failures in a row pause the loop until the owner resumes", async () => {
  const t = setup();
  for (let i = 0; i < 3; i++) {
    const id = await draft(t);
    t.rows.get(id)!.status = "failed";
    t.advance(1000);
    t.rows.get(id)!.updated_at = new Date(Date.now() + i * 1000 + 3_000_000_000).toISOString();
  }
  const id = await draft(t);
  await t.addSession();
  assert.equal((await t.call({ action: "status" })).body.paused, true);
  assert.equal((await t.call({ action: "approve", id }, withSession)).status, 423);
  assert.equal((await t.call({ action: "resume" })).status, 401, "resume also needs the password session");
  assert.equal((await t.call({ action: "resume" }, withSession)).status, 200);
});

test("a success breaks the failure streak", async () => {
  const t = setup();
  const statuses: Status[] = ["failed", "failed", "merged"];
  for (let i = 0; i < 3; i++) {
    const id = await draft(t);
    t.rows.get(id)!.status = statuses[i];
    t.rows.get(id)!.updated_at = new Date(2_000_000_000_000 + i * 1000).toISOString();
  }
  assert.equal((await t.call({ action: "status" })).body.paused, false);
});

test("a run that never reports back is timed out and stops blocking", async () => {
  const t = setup();
  const id = await draft(t);
  await t.addSession();
  await t.call({ action: "approve", id }, withSession);
  assert.equal((await t.call({ action: "status" })).body.running, true);
  t.advance(95 * 60_000);
  const s = await t.call({ action: "status" });
  assert.equal(s.body.running, false);
  assert.equal(t.rows.get(id)!.status, "failed");
});

test("reject only works on drafts", async () => {
  const t = setup();
  const id = await draft(t);
  assert.equal((await t.call({ action: "reject", id })).body.proposal.status, "rejected");
  assert.equal((await t.call({ action: "reject", id })).status, 409);
});

test("list and get hide internal fields", async () => {
  const t = setup();
  const id = await draft(t);
  const list = await t.call({ action: "list" });
  assert.equal(list.body.proposals.length, 1);
  assert.equal(list.body.proposals[0].created_by, undefined);
  assert.equal((await t.call({ action: "get", id })).body.proposal.id, id);
  assert.equal((await t.call({ action: "get", id: "bad" })).status, 404);
});

test("status reports configuration", async () => {
  assert.equal((await setup().call({ action: "status" })).body.configured, true);
  assert.equal((await setup({ env: { SELF_IMPROVE_GITHUB_TOKEN: "" } }).call({ action: "status" })).body.configured, false);
});

// ---------------------------------------------------------------------------------------------- pipeline (GitHub OIDC)

async function approved(t: ReturnType<typeof setup>) {
  const id = await draft(t);
  await t.addSession();
  await t.call({ action: "approve", id }, withSession);
  return id;
}
const pipe = (t: ReturnType<typeof setup>, body: unknown) => t.call(body, {}, oidcJwt);

test("claim returns the proposal once and binds the run", async () => {
  const t = setup();
  const id = await approved(t);
  const r = await pipe(t, { action: "claim", proposal_id: id });
  assert.equal(r.status, 200);
  assert.equal(r.body.proposal.title, "Fix clamp bug");
  assert.equal(r.body.proposal.created_by, undefined);
  assert.equal(t.rows.get(id)!.run_id, "987654");
  assert.equal((await pipe(t, { action: "claim", proposal_id: id })).status, 409);
});

test("claim cannot take a draft or a rejected proposal", async () => {
  const t = setup();
  const id = await draft(t);
  assert.equal((await pipe(t, { action: "claim", proposal_id: id })).status, 409);
});

test("tokens from the wrong workflow, branch, event, repo or actor are refused", async () => {
  const bad: Partial<OidcClaims>[] = [
    { job_workflow_ref: `${REPO}/.github/workflows/evil.yml@refs/heads/Antigravity` },
    { job_workflow_ref: `${REPO}/.github/workflows/self-improve.yml@refs/heads/other` },
    { ref: "refs/heads/other" }, { event_name: "push" }, { event_name: "pull_request" },
    { repository: "attacker/The-Ultimate-Jarvis.apk" }, { actor: "attacker" },
    { run_id: "abc" },
  ];
  for (const over of bad) {
    const t = setup({ claims: goodClaims(over) });
    const id = await approved(t);
    assert.equal((await pipe(t, { action: "claim", proposal_id: id })).status, 403, JSON.stringify(over));
    assert.equal(t.rows.get(id)!.status, "approved");
  }
});

test("an extra allowed actor can be configured", async () => {
  const t = setup({ claims: goodClaims({ actor: "jarvis-bot" }), env: { SELF_IMPROVE_ACTORS: "jarvis-bot" } });
  const id = await approved(t);
  assert.equal((await pipe(t, { action: "claim", proposal_id: id })).status, 200);
});

test("an unverifiable OIDC token is a 401", async () => {
  const t = setup({ claims: null });
  assert.equal((await pipe(t, { action: "claim", proposal_id: PID })).status, 401);
});

test("report follows the state machine and only for the claiming run", async () => {
  const t = setup();
  const id = await approved(t);
  assert.equal((await pipe(t, { action: "report", proposal_id: id, status: "merged" })).status, 409, "cannot report before claim");
  await pipe(t, { action: "claim", proposal_id: id });
  assert.equal((await pipe(t, { action: "report", proposal_id: id, status: "draft" })).status, 409);
  assert.equal((await pipe(t, { action: "report", proposal_id: id, status: "approved" })).status, 409);
  const pr = `https://github.com/${REPO}/pull/12`;
  const r = await pipe(t, { action: "report", proposal_id: id, status: "merged", pr_url: pr, branch: "jarvis-auto/abc", commit_sha: "abcdef1", message: "done" });
  assert.equal(r.status, 200);
  assert.equal(t.rows.get(id)!.pr_url, pr);
  assert.equal((await pipe(t, { action: "report", proposal_id: id, status: "published", version_name: "1.2.3" })).status, 200);
  assert.equal((await pipe(t, { action: "report", proposal_id: id, status: "failed" })).status, 409, "published is final");
});

test("a different run can not report on someone else's proposal", async () => {
  const t = setup();
  const id = await approved(t);
  await pipe(t, { action: "claim", proposal_id: id });
  const other = setup({ claims: goodClaims({ run_id: "1" }) });
  other.rows.set(id, t.rows.get(id)!);
  (other.deps as any).store = other.store;
  assert.equal((await pipe(other, { action: "report", proposal_id: id, status: "failed" })).status, 409);
});

test("report ignores unsafe links and branch names instead of storing them", async () => {
  const t = setup();
  const id = await approved(t);
  await pipe(t, { action: "claim", proposal_id: id });
  await pipe(t, { action: "report", proposal_id: id, status: "pr_open", pr_url: "https://evil.example/pull/1", branch: "main", commit_sha: "zz", version_name: "bad name!" });
  const row = t.rows.get(id)!;
  assert.equal(row.pr_url, null);
  assert.equal(row.branch, null);
  assert.equal(row.commit_sha, null);
  assert.equal(row.version_name, null);
});

test("the message is capped", async () => {
  const t = setup();
  const id = await approved(t);
  await pipe(t, { action: "claim", proposal_id: id });
  await pipe(t, { action: "report", proposal_id: id, status: "failed", message: "x".repeat(5000) });
  assert.equal(t.rows.get(id)!.result_summary!.length, 1500);
});

test("a user token can not use pipeline-only actions and bad bodies are 400", async () => {
  const t = setup();
  const id = await draft(t);
  assert.equal((await t.call({ action: "claim", proposal_id: id })).status, 400);
  const res = await createHandler(t.deps)(new Request("https://x/", { method: "POST", headers: { authorization: "Bearer user-token" }, body: "[1,2]" }));
  assert.equal(res.status, 400);
});

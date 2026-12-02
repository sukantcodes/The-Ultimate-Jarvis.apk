// Self-improvement request handler. Every authorization decision is made here, on the server.
//
// Two kinds of caller, told apart by the token's issuer:
//   * the JARVIS app, with the owner's Supabase access token  -> propose / list / get / reject / status / approve / resume
//   * the self-improve GitHub Actions run, with its OIDC token -> claim / report
//
// Anyone who is not the owner (guests, other accounts) gets the same "not_found" a made-up URL would give, so the
// feature does not reveal that it exists. Approving a change additionally needs the owner-password dashboard session,
// which a model or a tool call can never produce.

export const OWNER_EMAIL_DEFAULT = "sukantxplodeprime@gmail.com";
export const REPO_DEFAULT = "sukantcodes/The-Ultimate-Jarvis.apk";
export const BASE_BRANCH = "Antigravity";
export const WORKFLOW_FILE = "self-improve.yml";
export const GITHUB_ISSUER = "https://token.actions.githubusercontent.com";

export type Status =
  | "draft" | "approved" | "running" | "pr_open" | "merged" | "published" | "failed" | "rejected";
export const ACTIVE: Status[] = ["approved", "running"];
export const FINISHED: Status[] = ["pr_open", "merged", "published", "failed"];

export interface Proposal {
  id: string;
  created_at: string;
  updated_at: string;
  created_by: string;
  title: string;
  problem: string;
  plan: string;
  risk: "low" | "medium" | "high";
  files_hint: string[];
  status: Status;
  approved_at: string | null;
  run_id: string | null;
  run_url: string | null;
  pr_url: string | null;
  branch: string | null;
  commit_sha: string | null;
  version_name: string | null;
  result_summary: string | null;
}

export interface NewProposal {
  created_by: string;
  title: string;
  problem: string;
  plan: string;
  risk: "low" | "medium" | "high";
  files_hint: string[];
}

export interface Settings {
  max_runs_per_day: number;
  max_open_drafts: number;
  max_drafts_per_day: number;
  pause_after_failures: number;
  resume_at: string | null;
  stale_minutes: number;
}

export interface Store {
  settings(): Promise<Settings>;
  insert(p: NewProposal): Promise<Proposal>;
  get(id: string): Promise<Proposal | null>;
  list(limit: number): Promise<Proposal[]>;
  /** Atomic compare-and-set: applies the patch only if the row's status is one of `from`. Returns the new row or null. */
  update(id: string, from: Status[], patch: Partial<Proposal>): Promise<Proposal | null>;
  countCreatedSince(userId: string, sinceIso: string): Promise<number>;
  countWithStatus(statuses: Status[]): Promise<number>;
  countApprovedSince(sinceIso: string): Promise<number>;
  /** Statuses of the newest finished proposals (newest first), ignoring anything finished before `afterIso`. */
  recentFinished(limit: number, afterIso: string | null): Promise<Status[]>;
  staleActive(beforeIso: string): Promise<Proposal[]>;
  event(proposalId: string | null, actor: string, kind: string, detail: string): Promise<void>;
  session(tokenHash: string): Promise<{ user_id: string; expires_at: string; revoked_at: string | null } | null>;
  markResumed(atIso: string): Promise<void>;
}

export interface AppUser { id: string; email: string | null; emailConfirmed: boolean }

export interface OidcClaims {
  repository: string; ref: string; event_name: string; job_workflow_ref: string;
  actor: string; repository_owner: string; run_id: string;
}

export interface Deps {
  env: (name: string) => string | undefined;
  store: Store;
  authenticateUser: (token: string) => Promise<AppUser | null>;
  verifyOidc: (token: string, audience: string) => Promise<OidcClaims | null>;
  dispatch: (proposalId: string) => Promise<{ ok: boolean; status: number }>;
  sha256Hex: (value: string) => Promise<string>;
  now: () => Date;
}

const json = (body: unknown, status = 200): Response =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });

const NOT_FOUND = () => json({ error: "not_found" }, 404);
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const HINT = /^[A-Za-z0-9._\/-]{1,200}$/;
const SHA = /^[0-9a-f]{7,40}$/;
const RISKS = ["low", "medium", "high"];
const REPORTABLE: Record<string, Status[]> = {
  running: ["pr_open", "merged", "published", "failed"],
  merged: ["published", "failed"],
};

function publicView(p: Proposal) {
  return {
    id: p.id, created_at: p.created_at, updated_at: p.updated_at, title: p.title, problem: p.problem, plan: p.plan,
    risk: p.risk, files_hint: p.files_hint, status: p.status, approved_at: p.approved_at, run_url: p.run_url,
    pr_url: p.pr_url, branch: p.branch, version_name: p.version_name, result_summary: p.result_summary,
  };
}

function text(value: unknown, min: number, max: number): string | null {
  if (typeof value !== "string") return null;
  const v = value.replace(/\r\n/g, "\n").trim();
  return v.length >= min && v.length <= max ? v : null;
}

function tokenIssuer(token: string): string | null {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  try {
    const b64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const payload = JSON.parse(atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4)));
    return typeof payload.iss === "string" ? payload.iss : null;
  } catch {
    return null;
  }
}

export function createHandler(d: Deps) {
  const ownerEmail = () => (d.env("SELF_IMPROVE_OWNER_EMAIL") ?? OWNER_EMAIL_DEFAULT).trim().toLowerCase();
  const repo = () => d.env("SELF_IMPROVE_REPO") ?? REPO_DEFAULT;

  const isOwner = (u: AppUser): boolean => {
    if (!u.emailConfirmed || !u.email || u.email.trim().toLowerCase() !== ownerEmail()) return false;
    const raw = d.env("OWNER_USER_IDS")?.trim();
    if (!raw) return true;
    return raw.split(",").map((s) => s.trim().toLowerCase()).includes(u.id.toLowerCase());
  };

  const iso = (offsetMs = 0) => new Date(d.now().getTime() + offsetMs).toISOString();

  /** A run that never reported back (runner died, workflow cancelled) must not block the owner forever. */
  async function reapStale(): Promise<void> {
    const s = await d.store.settings();
    for (const p of await d.store.staleActive(iso(-s.stale_minutes * 60_000))) {
      const done = await d.store.update(p.id, ACTIVE, {
        status: "failed", result_summary: "The run did not finish in time and was stopped.",
      });
      if (done) await d.store.event(p.id, "system", "timed_out", `no report after ${s.stale_minutes} minutes`);
    }
  }

  async function isPaused(s: Settings): Promise<boolean> {
    const recent = await d.store.recentFinished(s.pause_after_failures, s.resume_at);
    return recent.length >= s.pause_after_failures && recent.every((x) => x === "failed");
  }

  async function requireDashboardSession(req: Request, user: AppUser): Promise<boolean> {
    const token = req.headers.get("x-dashboard-session") ?? "";
    if (token.length < 32 || token.length > 128) return false;
    const row = await d.store.session(await d.sha256Hex(token));
    if (!row || row.revoked_at || row.user_id !== user.id) return false;
    return new Date(row.expires_at).getTime() > d.now().getTime();
  }

  // ------------------------------------------------------------------------------------------ owner actions

  async function propose(user: AppUser, body: Record<string, unknown>): Promise<Response> {
    const title = text(body.title, 5, 120);
    const problem = text(body.problem, 20, 2000);
    const plan = text(body.plan, 20, 4000);
    const risk = typeof body.risk === "string" && RISKS.includes(body.risk) ? body.risk as Proposal["risk"] : null;
    if (!title || !problem || !plan || !risk) {
      return json({ error: "bad_request", message: "title (5-120), problem (20-2000), plan (20-4000) and risk (low|medium|high) are required." }, 400);
    }
    let hints: string[] = [];
    if (body.files_hint !== undefined) {
      if (!Array.isArray(body.files_hint) || body.files_hint.length > 8 ||
        !body.files_hint.every((h) => typeof h === "string" && HINT.test(h))) {
        return json({ error: "bad_request", message: "files_hint must be up to 8 plain file paths." }, 400);
      }
      hints = body.files_hint as string[];
    }
    const s = await d.store.settings();
    if (await d.store.countWithStatus(["draft"]) >= s.max_open_drafts) {
      return json({ error: "too_many_drafts", message: "Too many open drafts. Reject or approve some first." }, 429);
    }
    if (await d.store.countCreatedSince(user.id, iso(-86_400_000)) >= s.max_drafts_per_day) {
      return json({ error: "rate_limited", message: "Daily limit of new proposals reached." }, 429);
    }
    const row = await d.store.insert({ created_by: user.id, title, problem, plan, risk, files_hint: hints });
    await d.store.event(row.id, "owner", "proposed", title);
    return json({ proposal: publicView(row) }, 201);
  }

  async function approve(req: Request, user: AppUser, body: Record<string, unknown>): Promise<Response> {
    if (!await requireDashboardSession(req, user)) {
      return json({ error: "session_invalid", message: "Unlock the owner area with your password first." }, 401);
    }
    const id = typeof body.id === "string" && UUID.test(body.id) ? body.id : null;
    if (!id) return json({ error: "bad_request" }, 400);
    if (!d.env("SELF_IMPROVE_GITHUB_TOKEN")) {
      return json({ error: "not_configured", message: "Self-improvement is not fully set up yet." }, 503);
    }
    await reapStale();
    const s = await d.store.settings();
    if (await isPaused(s)) {
      return json({ error: "paused", message: "Paused after repeated failures. Review them, then resume." }, 423);
    }
    if (await d.store.countWithStatus(ACTIVE) > 0) {
      return json({ error: "busy", message: "Another improvement is already running." }, 409);
    }
    if (await d.store.countApprovedSince(iso(-86_400_000)) >= s.max_runs_per_day) {
      return json({ error: "daily_limit", message: `Limit of ${s.max_runs_per_day} improvements per day reached.` }, 429);
    }
    const claimed = await d.store.update(id, ["draft"], { status: "approved", approved_at: iso() });
    if (!claimed) return json({ error: "not_draft", message: "Only a draft can be approved." }, 409);
    await d.store.event(id, "owner", "approved", "approved with dashboard session");

    const sent = await d.dispatch(id);
    if (!sent.ok) {
      await d.store.update(id, ["approved"], { status: "draft", approved_at: null });
      await d.store.event(id, "system", "dispatch_failed", `GitHub answered ${sent.status}`);
      return json({ error: "dispatch_failed", message: "Could not start the build. Nothing changed." }, 502);
    }
    return json({ proposal: publicView(claimed) });
  }

  async function ownerAction(req: Request, user: AppUser, body: Record<string, unknown>): Promise<Response> {
    switch (body.action) {
      case "propose": return await propose(user, body);
      case "approve": return await approve(req, user, body);
      case "list": {
        await reapStale();
        const rows = await d.store.list(Math.min(30, Math.max(1, Number(body.limit) || 15)));
        return json({ proposals: rows.map(publicView) });
      }
      case "get": {
        const id = typeof body.id === "string" && UUID.test(body.id) ? body.id : null;
        const row = id ? await d.store.get(id) : null;
        return row ? json({ proposal: publicView(row) }) : json({ error: "not_found" }, 404);
      }
      case "reject": {
        const id = typeof body.id === "string" && UUID.test(body.id) ? body.id : null;
        const row = id ? await d.store.update(id, ["draft"], { status: "rejected" }) : null;
        if (!row) return json({ error: "not_draft", message: "Only a draft can be rejected." }, 409);
        await d.store.event(row.id, "owner", "rejected", "");
        return json({ proposal: publicView(row) });
      }
      case "status": {
        await reapStale();
        const s = await d.store.settings();
        return json({
          paused: await isPaused(s),
          running: await d.store.countWithStatus(ACTIVE) > 0,
          runs_today: await d.store.countApprovedSince(iso(-86_400_000)),
          max_runs_per_day: s.max_runs_per_day,
          open_drafts: await d.store.countWithStatus(["draft"]),
          configured: Boolean(d.env("SELF_IMPROVE_GITHUB_TOKEN")),
        });
      }
      case "resume": {
        if (!await requireDashboardSession(req, user)) {
          return json({ error: "session_invalid", message: "Unlock the owner area with your password first." }, 401);
        }
        await d.store.markResumed(iso());
        await d.store.event(null, "owner", "resumed", "pause cleared");
        return json({ ok: true });
      }
      default: return json({ error: "bad_request" }, 400);
    }
  }

  // ------------------------------------------------------------------------------------------ pipeline actions

  function workflowOk(c: OidcClaims, owner: string): boolean {
    const wanted = `${repo()}/.github/workflows/${WORKFLOW_FILE}@refs/heads/${BASE_BRANCH}`;
    const actors = (d.env("SELF_IMPROVE_ACTORS") ?? "").split(",").map((s) => s.trim().toLowerCase()).filter(Boolean);
    const actorOk = c.actor.toLowerCase() === owner.toLowerCase() || actors.includes(c.actor.toLowerCase());
    return c.repository === repo() && c.ref === `refs/heads/${BASE_BRANCH}` && c.event_name === "workflow_dispatch" &&
      c.job_workflow_ref === wanted && actorOk && /^\d{1,20}$/.test(c.run_id);
  }

  async function pipelineAction(claims: OidcClaims, body: Record<string, unknown>): Promise<Response> {
    if (!workflowOk(claims, claims.repository_owner)) return json({ error: "forbidden" }, 403);
    const id = typeof body.proposal_id === "string" && UUID.test(body.proposal_id) ? body.proposal_id : null;
    if (!id) return json({ error: "bad_request" }, 400);

    if (body.action === "claim") {
      const row = await d.store.update(id, ["approved"], {
        status: "running", run_id: claims.run_id, run_url: `https://github.com/${repo()}/actions/runs/${claims.run_id}`,
      });
      if (!row) return json({ error: "not_approved", message: "Nothing to claim." }, 409);
      await d.store.event(id, "pipeline", "claimed", `run ${claims.run_id}`);
      return json({ proposal: { id: row.id, title: row.title, problem: row.problem, plan: row.plan, risk: row.risk, files_hint: row.files_hint } });
    }

    if (body.action === "report") {
      const status = typeof body.status === "string" ? body.status as Status : null;
      const row = await d.store.get(id);
      if (!row || !status || row.run_id !== claims.run_id || !(REPORTABLE[row.status] ?? []).includes(status)) {
        return json({ error: "bad_transition" }, 409);
      }
      const patch: Partial<Proposal> = { status };
      const prefix = `https://github.com/${repo()}/pull/`;
      if (typeof body.pr_url === "string" && body.pr_url.startsWith(prefix) && /^[0-9]+$/.test(body.pr_url.slice(prefix.length))) patch.pr_url = body.pr_url;
      if (typeof body.branch === "string" && /^jarvis-auto\/[A-Za-z0-9._-]{1,80}$/.test(body.branch)) patch.branch = body.branch;
      if (typeof body.commit_sha === "string" && SHA.test(body.commit_sha)) patch.commit_sha = body.commit_sha;
      if (typeof body.version_name === "string" && /^[A-Za-z0-9._+-]{1,40}$/.test(body.version_name)) patch.version_name = body.version_name;
      if (typeof body.message === "string") patch.result_summary = body.message.slice(0, 1500);
      const done = await d.store.update(id, [row.status], patch);
      if (!done) return json({ error: "bad_transition" }, 409);
      await d.store.event(id, "pipeline", `reported_${status}`, (patch.result_summary ?? "").slice(0, 300));
      return json({ ok: true });
    }
    return json({ error: "bad_request" }, 400);
  }

  // ------------------------------------------------------------------------------------------ entry point

  return async (req: Request): Promise<Response> => {
    if (req.method !== "POST") return NOT_FOUND();
    try {
      const m = /^Bearer\s+(\S+)$/i.exec(req.headers.get("authorization") ?? "");
      if (!m) return json({ error: "unauthorized" }, 401);
      const token = m[1];

      let body: Record<string, unknown>;
      try {
        const parsed = await req.json();
        if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) return json({ error: "bad_request" }, 400);
        body = parsed as Record<string, unknown>;
      } catch {
        return json({ error: "bad_request" }, 400);
      }

      if (tokenIssuer(token) === GITHUB_ISSUER) {
        const audience = d.env("SELF_IMPROVE_AUDIENCE") ?? `${d.env("SUPABASE_URL")}/functions/v1/self-improve`;
        const claims = await d.verifyOidc(token, audience);
        return claims ? await pipelineAction(claims, body) : json({ error: "unauthorized" }, 401);
      }

      const user = await d.authenticateUser(token);
      if (!user) return json({ error: "unauthorized" }, 401);
      // Guests and every other account: indistinguishable from a URL that does not exist.
      if (!isOwner(user)) return NOT_FOUND();
      return await ownerAction(req, user, body);
    } catch (_e) {
      // Deliberately no logging of request content.
      return json({ error: "server_error" }, 500);
    }
  };
}

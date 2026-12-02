// Supabase adapters for the self-improve function: the data store, user authentication and the GitHub dispatch.
import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2.45.4";
import type { AppUser, NewProposal, Proposal, Settings, Status, Store } from "./handler.ts";
import { BASE_BRANCH, REPO_DEFAULT, WORKFLOW_FILE } from "./handler.ts";

/** Service-role client. The key only ever exists in the function environment, never in the app. */
export function adminClient(): SupabaseClient {
  return createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

export function userAuthenticator(admin: SupabaseClient) {
  return async (token: string): Promise<AppUser | null> => {
    const { data, error } = await admin.auth.getUser(token);
    if (error || !data.user) return null;
    return { id: data.user.id, email: data.user.email ?? null, emailConfirmed: Boolean(data.user.email_confirmed_at) };
  };
}

export function githubDispatcher(env: (n: string) => string | undefined) {
  return async (proposalId: string): Promise<{ ok: boolean; status: number }> => {
    const token = env("SELF_IMPROVE_GITHUB_TOKEN");
    if (!token) return { ok: false, status: 0 };
    const repo = env("SELF_IMPROVE_REPO") ?? REPO_DEFAULT;
    try {
      const res = await fetch(`https://api.github.com/repos/${repo}/actions/workflows/${WORKFLOW_FILE}/dispatches`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json",
          "X-GitHub-Api-Version": "2022-11-28", "Content-Type": "application/json", "User-Agent": "jarvis-self-improve",
        },
        body: JSON.stringify({ ref: BASE_BRANCH, inputs: { proposal_id: proposalId } }),
      });
      return { ok: res.status === 204, status: res.status };
    } catch {
      return { ok: false, status: 0 };
    }
  };
}

const COLUMNS = "id,created_at,updated_at,created_by,title,problem,plan,risk,files_hint,status,approved_at,run_id,run_url,pr_url,branch,commit_sha,version_name,result_summary";
const ok = <T>(r: { data: T | null; error: unknown }): T => {
  if (r.error || r.data === null) throw new Error("store");
  return r.data;
};

export function supabaseStore(db: SupabaseClient): Store {
  return {
    async settings(): Promise<Settings> {
      return ok(await db.from("self_improve_settings").select("*").eq("id", true).single()) as Settings;
    },
    async insert(p: NewProposal): Promise<Proposal> {
      return ok(await db.from("self_improve_proposals").insert(p).select(COLUMNS).single()) as Proposal;
    },
    async get(id: string): Promise<Proposal | null> {
      const { data } = await db.from("self_improve_proposals").select(COLUMNS).eq("id", id).maybeSingle();
      return (data as Proposal | null) ?? null;
    },
    async list(limit: number): Promise<Proposal[]> {
      return ok(await db.from("self_improve_proposals").select(COLUMNS).order("created_at", { ascending: false }).limit(limit)) as Proposal[];
    },
    async update(id: string, from: Status[], patch: Partial<Proposal>): Promise<Proposal | null> {
      const { data } = await db.from("self_improve_proposals")
        .update({ ...patch, updated_at: new Date().toISOString() }).eq("id", id).in("status", from).select(COLUMNS);
      return data && data.length === 1 ? data[0] as Proposal : null;
    },
    async countCreatedSince(userId: string, sinceIso: string): Promise<number> {
      const { count } = await db.from("self_improve_proposals").select("id", { count: "exact", head: true })
        .eq("created_by", userId).gte("created_at", sinceIso);
      return count ?? 0;
    },
    async countWithStatus(statuses: Status[]): Promise<number> {
      const { count } = await db.from("self_improve_proposals").select("id", { count: "exact", head: true }).in("status", statuses);
      return count ?? 0;
    },
    async countApprovedSince(sinceIso: string): Promise<number> {
      const { count } = await db.from("self_improve_proposals").select("id", { count: "exact", head: true }).gte("approved_at", sinceIso);
      return count ?? 0;
    },
    async recentFinished(limit: number, afterIso: string | null): Promise<Status[]> {
      let q = db.from("self_improve_proposals").select("status").in("status", ["pr_open", "merged", "published", "failed"]);
      if (afterIso) q = q.gt("updated_at", afterIso);
      const { data } = await q.order("updated_at", { ascending: false }).limit(limit);
      return (data ?? []).map((r: { status: Status }) => r.status);
    },
    async staleActive(beforeIso: string): Promise<Proposal[]> {
      const { data } = await db.from("self_improve_proposals").select(COLUMNS).in("status", ["approved", "running"]).lt("updated_at", beforeIso);
      return (data ?? []) as Proposal[];
    },
    async event(proposalId: string | null, actor: string, kind: string, detail: string): Promise<void> {
      await db.from("self_improve_events").insert({ proposal_id: proposalId, actor, kind, detail: detail.slice(0, 500) });
    },
    async session(tokenHash: string) {
      const { data } = await db.from("dashboard_sessions").select("user_id,expires_at,revoked_at").eq("token_hash", tokenHash).maybeSingle();
      return data ?? null;
    },
    async markResumed(atIso: string): Promise<void> {
      await db.from("self_improve_settings").update({ resume_at: atIso }).eq("id", true);
    },
  };
}

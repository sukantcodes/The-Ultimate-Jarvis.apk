import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2.45.4";
import {
  branchFromRef,
  buildApkUrl,
  DEFAULT_REPOSITORY,
  GITHUB_ISSUER,
  isAdminActor,
  isAllowedBranch,
  isWorkflowFile,
  type Jwks,
  type OidcClaims,
  validatePublishBody,
  verifyGithubOidc,
  verifyReleaseAsset,
  verifyTagCommit,
  WORKSPACE_WORKFLOW_FILE,
  WorkSpaceOtaError,
} from "./logic.ts";

// Administrative OTA publisher for JARVIS WorkSpace (`ai.jarrvis`).
// Authenticates solely via short-lived GitHub Actions OIDC tokens from workspace-ci.yml on an allowed branch,
// independently confirms the GitHub Release asset digest + size + tag commit via GitHub API, and records
// release metadata in the isolated "Jarvis WorkSpace OTA" Supabase project.

const REPOSITORY = Deno.env.get("WORKSPACE_OTA_GITHUB_REPOSITORY") ?? DEFAULT_REPOSITORY;
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });

function admin(): SupabaseClient {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new WorkSpaceOtaError("server_not_configured", 500);
  return createClient(url, key, { auth: { persistSession: false, autoRefreshToken: false } });
}

let jwksCache: { jwks: Jwks; at: number } | null = null;
async function githubJwks(): Promise<Jwks> {
  if (jwksCache && Date.now() - jwksCache.at < 60 * 60 * 1000) return jwksCache.jwks;
  const res = await fetch(`${GITHUB_ISSUER}/.well-known/jwks`);
  if (!res.ok) throw new WorkSpaceOtaError("github_jwks_unavailable", 503);
  const jwks = (await res.json()) as Jwks;
  jwksCache = { jwks, at: Date.now() };
  return jwks;
}

async function github(path: string): Promise<Record<string, unknown> | null> {
  const headers: Record<string, string> = {
    Accept: "application/vnd.github+json",
    "User-Agent": "jarvis-workspace-ota-publish",
    "X-GitHub-Api-Version": "2022-11-28",
  };
  const token = Deno.env.get("WORKSPACE_OTA_GITHUB_TOKEN") ?? Deno.env.get("OTA_GITHUB_TOKEN");
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`https://api.github.com/repos/${REPOSITORY}${path}`, { headers });
  if (res.status === 404) return null;
  if (!res.ok) throw new WorkSpaceOtaError("github_unavailable", 503);
  return (await res.json()) as Record<string, unknown>;
}

function rpcFailure(message: string | undefined): WorkSpaceOtaError {
  const known: Record<string, [string, number]> = {
    release_version_must_increase: ["release_version_must_increase", 409],
    release_tag_conflict: ["release_tag_conflict", 409],
    release_was_revoked: ["release_was_revoked", 409],
    channel_not_enabled: ["channel_not_enabled", 403],
    release_not_found: ["release_not_found", 404],
  };
  for (const key of Object.keys(known)) {
    if (message?.includes(key)) return new WorkSpaceOtaError(known[key][0], known[key][1]);
  }
  return new WorkSpaceOtaError("publish_failed", 500);
}

async function handle(req: Request): Promise<Response> {
  if (req.method !== "POST") throw new WorkSpaceOtaError("method_not_allowed", 405);
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  if (!supabaseUrl) throw new WorkSpaceOtaError("server_not_configured", 500);

  const authMatch = /^Bearer\s+(\S+)$/i.exec(req.headers.get("authorization") ?? "");
  if (!authMatch) throw new WorkSpaceOtaError("unauthorized", 401);

  let body: Record<string, unknown>;
  try {
    body = await req.json();
  } catch (_) {
    throw new WorkSpaceOtaError("bad_request", 400);
  }

  const audience = `${supabaseUrl.replace(/\/$/, "")}/functions/v1/workspace-ota-publish`;
  const claims: OidcClaims = await verifyGithubOidc(authMatch[1], {
    jwks: await githubJwks(),
    audience,
    repository: REPOSITORY,
  });

  if (!isWorkflowFile(claims, REPOSITORY, WORKSPACE_WORKFLOW_FILE)) {
    throw new WorkSpaceOtaError("workflow_not_allowed", 403);
  }
  const branch = branchFromRef(claims.ref);
  if (!isAllowedBranch(branch, Deno.env.get("WORKSPACE_OTA_ALLOWED_BRANCHES"))) {
    throw new WorkSpaceOtaError("branch_not_allowed", 403);
  }
  if (!isAdminActor(claims, Deno.env.get("WORKSPACE_OTA_ADMIN_ACTORS"))) {
    throw new WorkSpaceOtaError("actor_not_allowed", 403);
  }

  const action = typeof body.action === "string" ? body.action.trim() : "";
  const db = admin();

  if (action === "check_ready") {
    return json({ ok: true, branch, repository: REPOSITORY, workflow: WORKSPACE_WORKFLOW_FILE });
  }

  if (action === "publish") {
    if (claims.event_name !== "workflow_dispatch" && claims.event_name !== "push") {
      throw new WorkSpaceOtaError("event_not_allowed", 403);
    }
    const input = validatePublishBody(body, claims);

    const release = await github(`/releases/tags/${encodeURIComponent(input.tag)}`);
    if (!release) throw new WorkSpaceOtaError("release_not_found", 422);
    verifyReleaseAsset(release, input);

    const tagRef = await github(`/git/ref/tags/${encodeURIComponent(input.tag)}`);
    if (!tagRef) throw new WorkSpaceOtaError("tag_not_found", 422);
    verifyTagCommit(tagRef, input.commitSha);

    const { data, error } = await db.rpc("workspace_ota_publish_release", {
      p_channel: input.channel,
      p_version_code: input.versionCode,
      p_version_name: input.versionName,
      p_tag: input.tag,
      p_variant_suffix: input.variantSuffix,
      p_abi: input.abi,
      p_has_chroot: input.hasChroot,
      p_asset_name: input.assetName,
      p_apk_url: buildApkUrl(REPOSITORY, input.tag, input.assetName),
      p_size_bytes: input.sizeBytes,
      p_sha256: input.sha256,
      p_cert_sha256: input.certSha256,
      p_min_sdk: input.minSdk,
      p_target_sdk: input.targetSdk,
      p_min_supported_version_code: input.minSupportedVersionCode,
      p_is_mandatory: input.isMandatory,
      p_release_notes: input.releaseNotes,
      p_commit_sha: input.commitSha,
      p_run_id: input.runId,
      p_run_url: `https://github.com/${REPOSITORY}/actions/runs/${input.runId}`,
      p_published_by: claims.actor,
    });
    if (error || !data) throw rpcFailure(error?.message);
    return json({ ok: true, published: data }, 201);
  }

  if (action === "revoke") {
    if (claims.event_name !== "workflow_dispatch") throw new WorkSpaceOtaError("event_not_allowed", 403);
    const tag = typeof body.tag === "string" ? body.tag.trim() : "";
    if (!/^workspace-v[A-Za-z0-9._-]+$/.test(tag)) throw new WorkSpaceOtaError("bad_tag", 400);
    const { data, error } = await db.rpc("workspace_ota_revoke_release", { p_tag: tag });
    if (error || !data) throw rpcFailure(error?.message);
    return json({ ok: true, revoked: tag });
  }

  throw new WorkSpaceOtaError("unknown_action", 400);
}

Deno.serve(async (req: Request) => {
  try {
    return await handle(req);
  } catch (error) {
    if (error instanceof WorkSpaceOtaError) return json({ error: error.code }, error.status);
    return json({ error: "server_error" }, 500);
  }
});

import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2.45.4";

// Read-only OTA metadata feed for JARVIS WorkSpace (`ai.jarrvis`).
// Served by the dedicated "Jarvis WorkSpace OTA" Supabase project.
// APK binaries are hosted on GitHub Releases; Supabase serves only verified metadata, history, and compatibility.

const ALLOWED_CHANNELS = new Set(["stable", "beta"]);
const ALLOWED_SUFFIXES = new Set(["", "-chroot", "-x86_64"]);
const BASE_HEADERS = { "Content-Type": "application/json" };

interface AssetRow {
  variant_suffix: string;
  abi: string;
  has_chroot: boolean;
  asset_name: string;
  apk_url: string;
  size_bytes: number;
  sha256: string;
  cert_sha256: string;
  min_sdk: number;
}

interface ReleaseRow {
  id: string;
  channel: string;
  package_name: string;
  version_code: number;
  version_name: string;
  tag: string;
  min_sdk: number;
  target_sdk: number;
  min_supported_version_code: number;
  is_mandatory: boolean;
  release_notes: string;
  status: string;
  commit_sha: string;
  run_id: number | null;
  run_url: string | null;
  published_at: string;
  workspace_release_assets?: AssetRow[];
}

function adminClient(): SupabaseClient {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new Error("server_not_configured");
  return createClient(url, key, { auth: { persistSession: false, autoRefreshToken: false } });
}

async function etagOf(text: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  const hex = [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
  return `"${hex.slice(0, 24)}"`;
}

function pickAsset(assets: AssetRow[], suffix: string): AssetRow | null {
  const exact = assets.find((a) => a.variant_suffix === suffix);
  if (exact) return exact;
  if (suffix === "") return assets.find((a) => a.variant_suffix === "") ?? null;
  return null;
}

function serializeRelease(rel: ReleaseRow, preferredSuffix: string) {
  const assets = Array.isArray(rel.workspace_release_assets) ? rel.workspace_release_assets : [];
  const chosen = pickAsset(assets, preferredSuffix);
  if (!chosen) return null;
  return {
    id: rel.id,
    package_name: rel.package_name,
    channel: rel.channel,
    version_code: rel.version_code,
    version_name: rel.version_name,
    tag: rel.tag,
    variant_suffix: chosen.variant_suffix,
    abi: chosen.abi,
    has_chroot: chosen.has_chroot,
    asset_name: chosen.asset_name,
    apk_url: chosen.apk_url,
    size_bytes: chosen.size_bytes,
    sha256: chosen.sha256,
    cert_sha256: chosen.cert_sha256,
    min_sdk: chosen.min_sdk ?? rel.min_sdk,
    target_sdk: rel.target_sdk,
    min_supported_version_code: rel.min_supported_version_code,
    is_mandatory: rel.is_mandatory,
    is_critical: rel.is_mandatory,
    release_notes: rel.release_notes,
    status: rel.status,
    commit_sha: rel.commit_sha,
    run_id: rel.run_id,
    run_url: rel.run_url,
    published_at: rel.published_at,
    assets: assets.map((a) => ({
      suffix: a.variant_suffix,
      abi: a.abi,
      has_chroot: a.has_chroot,
      package_name: rel.package_name,
      version_code: rel.version_code,
      filename: a.asset_name,
      url: a.apk_url,
      size: a.size_bytes,
      sha256: a.sha256,
      signing_cert_sha256: a.cert_sha256,
      min_sdk: a.min_sdk,
    })),
  };
}

Deno.serve(async (req: Request) => {
  if (req.method !== "GET" && req.method !== "HEAD") {
    return new Response(JSON.stringify({ error: "method_not_allowed" }), { status: 405, headers: BASE_HEADERS });
  }
  try {
    const url = new URL(req.url);
    const channel = (url.searchParams.get("channel") ?? "stable").trim().toLowerCase();
    if (!ALLOWED_CHANNELS.has(channel)) {
      return new Response(JSON.stringify({ error: "invalid_channel" }), { status: 400, headers: BASE_HEADERS });
    }
    const suffix = (url.searchParams.get("suffix") ?? "").trim();
    if (!ALLOWED_SUFFIXES.has(suffix)) {
      return new Response(JSON.stringify({ error: "invalid_suffix" }), { status: 400, headers: BASE_HEADERS });
    }
    const limitRaw = Number(url.searchParams.get("limit") ?? "10");
    const limit = Number.isFinite(limitRaw) ? Math.min(Math.max(Math.trunc(limitRaw), 1), 25) : 10;

    const db = adminClient();
    const { data: channels, error: chErr } = await db
      .from("workspace_channels")
      .select("channel,is_enabled,description")
      .eq("is_enabled", true)
      .order("channel", { ascending: true });
    if (chErr || !channels) {
      return new Response(JSON.stringify({ error: "feed_unavailable" }), { status: 503, headers: BASE_HEADERS });
    }
    if (!channels.some((c) => c.channel === channel)) {
      return new Response(JSON.stringify({ error: "channel_disabled" }), { status: 404, headers: BASE_HEADERS });
    }

    const queryChannels = channel === "beta" ? ["stable", "beta"] : ["stable"];
    const { data: rows, error: relErr } = await db
      .from("workspace_releases")
      .select(
        "id,channel,package_name,version_code,version_name,tag,min_sdk,target_sdk,min_supported_version_code," +
          "is_mandatory,release_notes,status,commit_sha,run_id,run_url,published_at," +
          "workspace_release_assets(variant_suffix,abi,has_chroot,asset_name,apk_url,size_bytes,sha256,cert_sha256,min_sdk)",
      )
      .in("channel", queryChannels)
      .eq("status", "published")
      .order("version_code", { ascending: false })
      .limit(limit);

    if (relErr || !rows) {
      return new Response(JSON.stringify({ error: "feed_unavailable" }), { status: 503, headers: BASE_HEADERS });
    }

    const history = (rows as unknown as ReleaseRow[])
      .map((r) => serializeRelease(r, suffix))
      .filter((r): r is NonNullable<typeof r> => r !== null);

    const payloadObj = {
      schema_version: 1,
      package_name: "ai.jarrvis",
      channel,
      suffix,
      channels,
      latest: history[0] ?? null,
      history,
    };
    const body = JSON.stringify(payloadObj);
    const etag = await etagOf(body);
    const cacheHeaders = { "Cache-Control": "public, max-age=60", ETag: etag };
    const ifNoneMatch = (req.headers.get("if-none-match") ?? "").trim();
    if (ifNoneMatch === etag || ifNoneMatch.replace(/^W\//i, "") === etag) {
      return new Response(null, { status: 304, headers: cacheHeaders });
    }
    if (req.method === "HEAD") {
      return new Response(null, { status: 200, headers: { ...BASE_HEADERS, ...cacheHeaders } });
    }
    return new Response(body, { status: 200, headers: { ...BASE_HEADERS, ...cacheHeaders } });
  } catch (_err) {
    return new Response(JSON.stringify({ error: "server_error" }), { status: 500, headers: BASE_HEADERS });
  }
});

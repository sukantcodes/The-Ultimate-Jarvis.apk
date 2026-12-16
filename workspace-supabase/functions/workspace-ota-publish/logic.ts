// Pure, dependency-free validation & OIDC logic for workspace-ota-publish.
// Uses WebCrypto and standard TypeScript so it runs identically on Deno (Supabase Edge) and Node 24 tests.

export const GITHUB_ISSUER = "https://token.actions.githubusercontent.com";
export const DEFAULT_REPOSITORY = "sukantcodes/The-Ultimate-Jarvis.apk";
export const WORKSPACE_WORKFLOW_FILE = "workspace-ci.yml";
export const WORKSPACE_PACKAGE_NAME = "ai.jarrvis";
export const MAX_APK_BYTES = 400_000_000;
export const ALLOWED_BRANCHES = new Set(["Jarvis-WorkSpace", "Antigravity"]);
export const ALLOWED_CHANNELS = new Set(["stable", "beta"]);
export const ALLOWED_SUFFIXES = new Set(["", "-chroot", "-x86_64"]);

export class WorkSpaceOtaError extends Error {
  code: string;
  status: number;
  constructor(code: string, status = 400) {
    super(code);
    this.code = code;
    this.status = status;
  }
}

export interface OidcClaims {
  iss: string;
  aud: string | string[];
  sub: string;
  exp: number;
  nbf?: number;
  repository: string;
  repository_owner: string;
  ref: string;
  sha: string;
  run_id: string;
  event_name: string;
  actor: string;
  job_workflow_ref: string;
  [key: string]: unknown;
}

export interface Jwks {
  keys: Array<Record<string, unknown>>;
}

const textDecoder = new TextDecoder();

export function b64urlToBytes(value: string): Uint8Array {
  const b64 = value.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(value.length / 4) * 4, "=");
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function parseJsonPart(part: string): Record<string, unknown> {
  try {
    const value = JSON.parse(textDecoder.decode(b64urlToBytes(part)));
    if (value && typeof value === "object" && !Array.isArray(value)) return value as Record<string, unknown>;
  } catch (_) {
    // fall through
  }
  throw new WorkSpaceOtaError("oidc_malformed", 401);
}

export async function verifyGithubOidc(
  token: string,
  opts: { jwks: Jwks; audience: string; repository: string; nowSeconds?: number },
): Promise<OidcClaims> {
  const parts = token.split(".");
  if (parts.length !== 3 || parts.some((p) => !/^[A-Za-z0-9_-]+$/.test(p))) {
    throw new WorkSpaceOtaError("oidc_malformed", 401);
  }
  const header = parseJsonPart(parts[0]);
  const payload = parseJsonPart(parts[1]);
  if (header.alg !== "RS256" || typeof header.kid !== "string") {
    throw new WorkSpaceOtaError("oidc_bad_header", 401);
  }
  const jwk = opts.jwks.keys.find((k) => k.kid === header.kid && k.kty === "RSA");
  if (!jwk) throw new WorkSpaceOtaError("oidc_unknown_key", 401);

  const key = await crypto.subtle.importKey(
    "jwk",
    { kty: "RSA", n: jwk.n as string, e: jwk.e as string, alg: "RS256", ext: true },
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"],
  );
  const signed = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const ok = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, b64urlToBytes(parts[2]), signed);
  if (!ok) throw new WorkSpaceOtaError("oidc_bad_signature", 401);

  const now = opts.nowSeconds ?? Math.floor(Date.now() / 1000);
  const skew = 60;
  if (payload.iss !== GITHUB_ISSUER) throw new WorkSpaceOtaError("oidc_bad_issuer", 401);
  const aud = payload.aud;
  const audOk = Array.isArray(aud) ? aud.includes(opts.audience) : aud === opts.audience;
  if (!audOk) throw new WorkSpaceOtaError("oidc_bad_audience", 401);
  if (typeof payload.exp !== "number" || payload.exp + skew < now) {
    throw new WorkSpaceOtaError("oidc_expired", 401);
  }
  if (typeof payload.nbf === "number" && payload.nbf - skew > now) {
    throw new WorkSpaceOtaError("oidc_not_yet_valid", 401);
  }
  for (const field of ["repository", "repository_owner", "ref", "sha", "run_id", "event_name", "actor", "job_workflow_ref"]) {
    if (typeof payload[field] !== "string" || !(payload[field] as string)) {
      throw new WorkSpaceOtaError("oidc_missing_claim", 401);
    }
  }
  if ((payload.repository as string).toLowerCase() !== opts.repository.toLowerCase()) {
    throw new WorkSpaceOtaError("oidc_wrong_repository", 403);
  }
  return payload as unknown as OidcClaims;
}

export function branchFromRef(ref: string): string {
  if (!ref.startsWith("refs/heads/")) throw new WorkSpaceOtaError("not_a_branch_ref", 403);
  const branch = ref.slice("refs/heads/".length);
  if (!/^[A-Za-z0-9][A-Za-z0-9._/-]{0,98}$/.test(branch)) {
    throw new WorkSpaceOtaError("invalid_branch", 403);
  }
  return branch;
}

export function isAllowedBranch(branch: string, envList?: string): boolean {
  const configured = (envList ?? "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  const allowed = configured.length > 0 ? new Set(configured) : ALLOWED_BRANCHES;
  return allowed.has(branch);
}

export function isAdminActor(claims: OidcClaims, adminActorsEnv?: string): boolean {
  const configured = (adminActorsEnv ?? "")
    .split(",")
    .map((v) => v.trim().toLowerCase())
    .filter(Boolean);
  const allowed = configured.length > 0 ? configured : [claims.repository_owner.toLowerCase()];
  return allowed.includes(claims.actor.toLowerCase());
}

export function isWorkflowFile(claims: OidcClaims, repository: string, file: string): boolean {
  const expected = `${repository.toLowerCase()}/.github/workflows/${file.toLowerCase()}@${claims.ref.toLowerCase()}`;
  return claims.job_workflow_ref.toLowerCase() === expected;
}

export function expectedTag(versionName: string): string {
  return `workspace-v${versionName}`;
}

export function expectedAssetName(versionName: string, variantSuffix: string): string {
  return `JARVIS-WorkSpace-v${versionName}${variantSuffix}.apk`;
}

export function buildApkUrl(repository: string, tag: string, asset: string): string {
  return `https://github.com/${repository}/releases/download/${encodeURIComponent(tag)}/${encodeURIComponent(asset)}`;
}

export interface WorkSpacePublishInput {
  packageName: string;
  channel: "stable" | "beta";
  versionCode: number;
  versionName: string;
  tag: string;
  variantSuffix: "" | "-chroot" | "-x86_64";
  abi: "arm64" | "x86_64";
  hasChroot: boolean;
  assetName: string;
  sizeBytes: number;
  sha256: string;
  certSha256: string;
  minSdk: number;
  targetSdk: number;
  minSupportedVersionCode: number;
  isMandatory: boolean;
  releaseNotes: string;
  commitSha: string;
  runId: number;
}

function int(value: unknown, min: number, max: number, code: string): number {
  const n = typeof value === "string" && /^\d{1,15}$/.test(value) ? Number(value) : value;
  if (typeof n !== "number" || !Number.isSafeInteger(n) || n < min || n > max) {
    throw new WorkSpaceOtaError(code);
  }
  return n;
}

function hex64(value: unknown, code: string): string {
  if (typeof value !== "string" || !/^[A-Fa-f0-9]{64}$/.test(value)) {
    throw new WorkSpaceOtaError(code);
  }
  return value.toUpperCase();
}

export function validatePublishBody(body: Record<string, unknown>, claims: OidcClaims): WorkSpacePublishInput {
  const packageName = typeof body.package_name === "string" ? body.package_name.trim() : WORKSPACE_PACKAGE_NAME;
  if (packageName !== WORKSPACE_PACKAGE_NAME) throw new WorkSpaceOtaError("bad_package_name");

  const channelRaw = typeof body.channel === "string" ? body.channel.trim().toLowerCase() : "";
  if (!ALLOWED_CHANNELS.has(channelRaw)) throw new WorkSpaceOtaError("bad_channel");
  const channel = channelRaw as "stable" | "beta";

  const versionCode = int(body.version_code, 1, 2_100_000_000, "bad_version_code");
  const versionName = typeof body.version_name === "string" ? body.version_name.trim() : "";
  if (versionName.length === 0 || versionName.length > 40) throw new WorkSpaceOtaError("bad_version_name");
  if (channel === "stable" && !/^\d+\.\d+\.\d+$/.test(versionName)) {
    throw new WorkSpaceOtaError("bad_stable_version_name");
  }
  if (channel === "beta" && !/^\d+\.\d+\.\d+-beta\.[1-9]\d*$/.test(versionName)) {
    throw new WorkSpaceOtaError("bad_beta_version_name");
  }

  const tag = typeof body.tag === "string" ? body.tag.trim() : "";
  if (tag !== expectedTag(versionName)) throw new WorkSpaceOtaError("bad_tag");

  const suffixRaw = typeof body.variant_suffix === "string" ? body.variant_suffix.trim() : "";
  if (!ALLOWED_SUFFIXES.has(suffixRaw)) throw new WorkSpaceOtaError("bad_variant_suffix");
  const variantSuffix = suffixRaw as "" | "-chroot" | "-x86_64";

  const expectedAbi: "arm64" | "x86_64" = variantSuffix === "-x86_64" ? "x86_64" : "arm64";
  const expectedChroot = variantSuffix !== "";
  const abiRaw = typeof body.abi === "string" ? body.abi.trim() : expectedAbi;
  if (abiRaw !== expectedAbi) throw new WorkSpaceOtaError("bad_abi");
  const hasChroot = typeof body.has_chroot === "boolean" ? body.has_chroot : expectedChroot;
  if (hasChroot !== expectedChroot) throw new WorkSpaceOtaError("bad_chroot_flag");

  const assetName = typeof body.asset_name === "string" ? body.asset_name.trim() : "";
  if (assetName !== expectedAssetName(versionName, variantSuffix)) {
    throw new WorkSpaceOtaError("bad_asset_name");
  }

  const sizeBytes = int(body.size_bytes, 1, MAX_APK_BYTES, "bad_size");
  const sha256 = hex64(body.sha256, "bad_sha256");
  const certSha256 = hex64(body.cert_sha256, "bad_cert_sha256");
  const minSdk = int(body.min_sdk ?? 24, 24, 99, "bad_min_sdk");
  const targetSdk = int(body.target_sdk ?? 28, 24, 99, "bad_target_sdk");
  const minSupportedVersionCode = int(
    body.min_supported_version_code ?? 1,
    1,
    versionCode,
    "bad_min_supported",
  );
  const isMandatory = typeof body.is_mandatory === "boolean" ? body.is_mandatory : false;
  const releaseNotes = typeof body.release_notes === "string" ? body.release_notes : "";
  if (releaseNotes.length > 16000) throw new WorkSpaceOtaError("notes_too_long");

  const commitSha = typeof body.commit_sha === "string" ? body.commit_sha.toLowerCase() : "";
  if (!/^[0-9a-f]{40}$/.test(commitSha) || commitSha !== claims.sha.toLowerCase()) {
    throw new WorkSpaceOtaError("commit_mismatch", 403);
  }
  const runId = int(body.run_id, 1, Number.MAX_SAFE_INTEGER, "bad_run_id");
  if (String(runId) !== claims.run_id) throw new WorkSpaceOtaError("run_mismatch", 403);

  return {
    packageName,
    channel,
    versionCode,
    versionName,
    tag,
    variantSuffix,
    abi: expectedAbi,
    hasChroot,
    assetName,
    sizeBytes,
    sha256,
    certSha256,
    minSdk,
    targetSdk,
    minSupportedVersionCode,
    isMandatory,
    releaseNotes,
    commitSha,
    runId,
  };
}

export function verifyReleaseAsset(release: Record<string, unknown>, input: WorkSpacePublishInput): void {
  if (release.draft === true) throw new WorkSpaceOtaError("release_is_draft", 422);
  if (release.tag_name !== input.tag) throw new WorkSpaceOtaError("release_tag_mismatch", 422);
  const assets = Array.isArray(release.assets) ? (release.assets as Array<Record<string, unknown>>) : [];
  const asset = assets.find((a) => a.name === input.assetName);
  if (!asset) throw new WorkSpaceOtaError("asset_not_found", 422);
  if (asset.state !== "uploaded") throw new WorkSpaceOtaError("asset_not_uploaded", 422);
  if (asset.size !== input.sizeBytes) throw new WorkSpaceOtaError("asset_size_mismatch", 422);
  if (typeof asset.digest !== "string" || !asset.digest) {
    throw new WorkSpaceOtaError("asset_digest_unavailable", 422);
  }
  if (asset.digest.toLowerCase() !== `sha256:${input.sha256.toLowerCase()}`) {
    throw new WorkSpaceOtaError("asset_digest_mismatch", 422);
  }
}

export function verifyTagCommit(tagRef: Record<string, unknown>, commitSha: string): void {
  const object = tagRef.object as Record<string, unknown> | undefined;
  if (!object || object.type !== "commit" || typeof object.sha !== "string") {
    throw new WorkSpaceOtaError("tag_not_a_commit", 422);
  }
  if (object.sha.toLowerCase() !== commitSha.toLowerCase()) {
    throw new WorkSpaceOtaError("tag_commit_mismatch", 422);
  }
}

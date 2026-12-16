import test from "node:test";
import assert from "node:assert/strict";
import {
  branchFromRef,
  buildApkUrl,
  expectedAssetName,
  expectedTag,
  GITHUB_ISSUER,
  isAdminActor,
  isAllowedBranch,
  isWorkflowFile,
  type OidcClaims,
  validatePublishBody,
  verifyGithubOidc,
  verifyReleaseAsset,
  verifyTagCommit,
  WORKSPACE_WORKFLOW_FILE,
  WorkSpaceOtaError,
} from "./logic.ts";

const REPO = "sukantcodes/The-Ultimate-Jarvis.apk";
const AUD = "https://iytmispszoiueaxqbtrg.supabase.co/functions/v1/workspace-ota-publish";
const SHA = "a".repeat(40);
const HASH = "ab".repeat(32).toUpperCase();
const NOW = 1_800_000_000;

const b64url = (data: Uint8Array | string) =>
  Buffer.from(typeof data === "string" ? data : data).toString("base64url");

async function makeKey() {
  const pair = await crypto.subtle.generateKey(
    { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" },
    true,
    ["sign", "verify"],
  );
  const jwk = await crypto.subtle.exportKey("jwk", pair.publicKey);
  return { pair, jwks: { keys: [{ ...jwk, kid: "k1", kty: "RSA" }] } };
}

function claims(over: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    iss: GITHUB_ISSUER,
    aud: AUD,
    sub: `repo:${REPO}:ref:refs/heads/Jarvis-WorkSpace`,
    exp: NOW + 300,
    nbf: NOW - 10,
    repository: REPO,
    repository_owner: "sukantcodes",
    ref: "refs/heads/Jarvis-WorkSpace",
    sha: SHA,
    run_id: "777",
    event_name: "workflow_dispatch",
    actor: "sukantcodes",
    job_workflow_ref: `${REPO}/.github/workflows/${WORKSPACE_WORKFLOW_FILE}@refs/heads/Jarvis-WorkSpace`,
    ...over,
  };
}

async function sign(pair: CryptoKeyPair, payload: Record<string, unknown>, header: Record<string, unknown> = {}) {
  const h = b64url(JSON.stringify({ alg: "RS256", typ: "JWT", kid: "k1", ...header }));
  const p = b64url(JSON.stringify(payload));
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", pair.privateKey, new TextEncoder().encode(`${h}.${p}`));
  return `${h}.${p}.${b64url(new Uint8Array(sig))}`;
}

function body(over: Record<string, unknown> = {}) {
  return {
    package_name: "ai.jarrvis",
    channel: "stable",
    version_code: 170,
    version_name: "2.0.10",
    tag: "workspace-v2.0.10",
    variant_suffix: "",
    abi: "arm64",
    has_chroot: false,
    asset_name: "JARVIS-WorkSpace-v2.0.10.apk",
    size_bytes: 78_000_000,
    sha256: HASH.toLowerCase(),
    cert_sha256: HASH,
    min_sdk: 24,
    target_sdk: 28,
    min_supported_version_code: 2,
    is_mandatory: false,
    release_notes: "1. Release test",
    commit_sha: SHA,
    run_id: 777,
    ...over,
  };
}

test("accepts valid WorkSpace GitHub OIDC token and gates branch/workflow/actor", async () => {
  const { pair, jwks } = await makeKey();
  const c = (await verifyGithubOidc(await sign(pair, claims()), {
    jwks,
    audience: AUD,
    repository: REPO,
    nowSeconds: NOW,
  })) as unknown as OidcClaims;
  assert.equal(branchFromRef(c.ref), "Jarvis-WorkSpace");
  assert.ok(isAllowedBranch("Jarvis-WorkSpace"));
  assert.ok(isAllowedBranch("Antigravity"));
  assert.ok(!isAllowedBranch("main"));
  assert.ok(!isAllowedBranch("some-unrelated-branch"));
  assert.ok(isAllowedBranch("Antigravity", "Jarvis-WorkSpace,Antigravity"));
  assert.ok(!isAllowedBranch("main", "Jarvis-WorkSpace,Antigravity"));
  assert.ok(isWorkflowFile(c, REPO, WORKSPACE_WORKFLOW_FILE));
  assert.ok(!isWorkflowFile(c, REPO, "build.yml"));
  assert.ok(isAdminActor(c));
  assert.ok(!isAdminActor({ ...c, actor: "random-user" }));
});

test("validates stable and beta publish payloads and rejects mismatches", () => {
  const c = claims() as unknown as OidcClaims;
  const stable = validatePublishBody(body(), c);
  assert.equal(stable.packageName, "ai.jarrvis");
  assert.equal(stable.sha256, HASH);

  const beta = validatePublishBody(
    body({
      channel: "beta",
      version_code: 171,
      version_name: "2.1.0-beta.1",
      tag: "workspace-v2.1.0-beta.1",
      variant_suffix: "-chroot",
      abi: "arm64",
      has_chroot: true,
      asset_name: "JARVIS-WorkSpace-v2.1.0-beta.1-chroot.apk",
    }),
    c,
  );
  assert.equal(beta.channel, "beta");
  assert.equal(beta.hasChroot, true);

  const expectErr = (over: Record<string, unknown>, code: string) =>
    assert.throws(
      () => validatePublishBody(body(over), c),
      (e: unknown) => e instanceof WorkSpaceOtaError && e.code === code,
    );

  expectErr({ package_name: "com.jarvis.assistant" }, "bad_package_name");
  expectErr({ channel: "stable", version_name: "2.0.10-beta.1" }, "bad_stable_version_name");
  expectErr({ channel: "beta", version_name: "2.0.10" }, "bad_beta_version_name");
  expectErr({ tag: "ota-antigravity-170" }, "bad_tag");
  expectErr({ abi: "x86_64" }, "bad_abi");
  expectErr({ has_chroot: true }, "bad_chroot_flag");
  expectErr({ asset_name: "AntiGem-v2.0.10.apk" }, "bad_asset_name");
  expectErr({ commit_sha: "b".repeat(40) }, "commit_mismatch");
  expectErr({ run_id: 999 }, "run_mismatch");
});

test("verifies GitHub release asset and tag commit", () => {
  const input = validatePublishBody(body(), claims() as unknown as OidcClaims);
  assert.equal(expectedTag("2.0.10"), "workspace-v2.0.10");
  assert.equal(expectedAssetName("2.0.10", "-x86_64"), "JARVIS-WorkSpace-v2.0.10-x86_64.apk");
  assert.equal(
    buildApkUrl(REPO, input.tag, input.assetName),
    `https://github.com/${REPO}/releases/download/workspace-v2.0.10/JARVIS-WorkSpace-v2.0.10.apk`,
  );

  verifyReleaseAsset(
    {
      tag_name: "workspace-v2.0.10",
      draft: false,
      assets: [
        {
          name: "JARVIS-WorkSpace-v2.0.10.apk",
          state: "uploaded",
          size: 78_000_000,
          digest: `sha256:${HASH.toLowerCase()}`,
        },
      ],
    },
    input,
  );
  verifyTagCommit({ object: { type: "commit", sha: SHA } }, SHA);
});

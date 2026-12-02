import test from "node:test";
import assert from "node:assert/strict";
import { createOidcVerifier } from "./oidc.ts";

const AUD = "https://x.supabase.co/functions/v1/self-improve";
const ISS = "https://token.actions.githubusercontent.com";
const b64u = (b: ArrayBuffer | Uint8Array | string) => {
  const bytes = typeof b === "string" ? new TextEncoder().encode(b) : new Uint8Array(b);
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};
const NOW = new Date("2026-12-02T10:00:00Z");
const nowSec = Math.floor(NOW.getTime() / 1000);

async function keypair() {
  return await crypto.subtle.generateKey({ name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" }, true, ["sign", "verify"]);
}
const goodPayload = (over: Record<string, unknown> = {}) => ({
  iss: ISS, aud: AUD, exp: nowSec + 300, nbf: nowSec - 10, repository: "o/r", ref: "refs/heads/Antigravity", event_name: "workflow_dispatch",
  job_workflow_ref: "o/r/.github/workflows/self-improve.yml@refs/heads/Antigravity", actor: "o", repository_owner: "o", run_id: "1", ...over,
});
async function sign(key: CryptoKey, payload: unknown, header: Record<string, unknown> = { alg: "RS256", kid: "k1" }) {
  const head = `${b64u(JSON.stringify(header))}.${b64u(JSON.stringify(payload))}`;
  return `${head}.${b64u(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(head)))}`;
}
async function verifierFor(pub: CryptoKey, kid = "k1") {
  const jwk = await crypto.subtle.exportKey("jwk", pub);
  let fetches = 0;
  const v = createOidcVerifier(async () => { fetches++; return { ok: true, json: async () => ({ keys: [{ kid, kty: "RSA", n: jwk.n, e: jwk.e }] }) }; }, () => NOW);
  return { v, fetches: () => fetches };
}

test("accepts a correctly signed token", async () => {
  const kp = await keypair();
  const { v } = await verifierFor(kp.publicKey);
  const claims = await v(await sign(kp.privateKey, goodPayload()), AUD);
  assert.equal(claims?.repository, "o/r");
  assert.equal(claims?.run_id, "1");
});

test("rejects wrong audience, issuer, expiry and future nbf", async () => {
  const kp = await keypair();
  const { v } = await verifierFor(kp.publicKey);
  for (const over of [{ aud: "https://other" }, { iss: "https://evil" }, { exp: nowSec - 1 }, { nbf: nowSec + 600 }, { exp: "soon" }]) {
    assert.equal(await v(await sign(kp.privateKey, goodPayload(over)), AUD), null, JSON.stringify(over));
  }
});

test("accepts an audience list that contains ours", async () => {
  const kp = await keypair();
  const { v } = await verifierFor(kp.publicKey);
  assert.ok(await v(await sign(kp.privateKey, goodPayload({ aud: ["a", AUD] })), AUD));
});

test("rejects a token signed by a different key", async () => {
  const real = await keypair(), attacker = await keypair();
  const { v } = await verifierFor(real.publicKey);
  assert.equal(await v(await sign(attacker.privateKey, goodPayload()), AUD), null);
});

test("rejects tampered payloads", async () => {
  const kp = await keypair();
  const { v } = await verifierFor(kp.publicKey);
  const [h, , s] = (await sign(kp.privateKey, goodPayload())).split(".");
  assert.equal(await v(`${h}.${b64u(JSON.stringify(goodPayload({ actor: "attacker" })))}.${s}`, AUD), null);
});

test("rejects alg none, wrong alg, missing kid and unknown kid", async () => {
  const kp = await keypair();
  const { v } = await verifierFor(kp.publicKey);
  assert.equal(await v(`${b64u(JSON.stringify({ alg: "none", kid: "k1" }))}.${b64u(JSON.stringify(goodPayload()))}.`, AUD), null);
  assert.equal(await v(await sign(kp.privateKey, goodPayload(), { alg: "HS256", kid: "k1" }), AUD), null);
  assert.equal(await v(await sign(kp.privateKey, goodPayload(), { alg: "RS256" }), AUD), null);
  assert.equal(await v(await sign(kp.privateKey, goodPayload(), { alg: "RS256", kid: "other" }), AUD), null);
});

test("rejects missing claims and malformed tokens without throwing", async () => {
  const kp = await keypair();
  const { v } = await verifierFor(kp.publicKey);
  const p = goodPayload(); delete (p as any).repository;
  assert.equal(await v(await sign(kp.privateKey, p), AUD), null);
  for (const junk of ["", "a.b", "a.b.c", "....", "€.€.€"]) assert.equal(await v(junk, AUD), null);
});

test("keys are cached, and re-fetched once when the key id is new", async () => {
  const kp = await keypair();
  const { v, fetches } = await verifierFor(kp.publicKey);
  const t = await sign(kp.privateKey, goodPayload());
  await v(t, AUD); await v(t, AUD);
  assert.equal(fetches(), 1);
  await v(await sign(kp.privateKey, goodPayload(), { alg: "RS256", kid: "rotated" }), AUD);
  assert.equal(fetches(), 2);
});

test("a failing key fetch fails closed", async () => {
  const kp = await keypair();
  const v = createOidcVerifier(async () => ({ ok: false, json: async () => ({}) }), () => NOW);
  assert.equal(await v(await sign(kp.privateKey, goodPayload()), AUD), null);
});

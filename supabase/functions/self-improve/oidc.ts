// Verifies a GitHub Actions OIDC token (RS256) against GitHub's published keys, using only WebCrypto.
// Returns the claims the handler needs, or null for anything wrong: bad signature, wrong issuer or audience,
// expired, malformed. It never throws for bad input.

import type { OidcClaims } from "./handler.ts";

const ISSUER = "https://token.actions.githubusercontent.com";
const JWKS_URL = `${ISSUER}/.well-known/jwks`;

interface Jwk { kid?: string; kty?: string; alg?: string; n?: string; e?: string; use?: string }
export type FetchLike = (url: string) => Promise<{ ok: boolean; json: () => Promise<unknown> }>;

function b64urlToBytes(s: string): Uint8Array {
  const b64 = s.replace(/-/g, "+").replace(/_/g, "/");
  const bin = atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}

const decoder = new TextDecoder();
const parseJson = (bytes: Uint8Array): Record<string, unknown> | null => {
  try {
    const v = JSON.parse(decoder.decode(bytes));
    return typeof v === "object" && v !== null && !Array.isArray(v) ? v as Record<string, unknown> : null;
  } catch {
    return null;
  }
};

export function createOidcVerifier(fetchFn: FetchLike, now: () => Date) {
  let cache: { at: number; keys: Jwk[] } | null = null;

  async function keys(force: boolean): Promise<Jwk[]> {
    if (!force && cache && now().getTime() - cache.at < 600_000) return cache.keys;
    const res = await fetchFn(JWKS_URL);
    if (!res.ok) return cache?.keys ?? [];
    const data = await res.json() as { keys?: Jwk[] };
    const list = Array.isArray(data.keys) ? data.keys : [];
    cache = { at: now().getTime(), keys: list };
    return list;
  }

  return async function verify(token: string, audience: string): Promise<OidcClaims | null> {
    try {
      const parts = token.split(".");
      if (parts.length !== 3) return null;
      const header = parseJson(b64urlToBytes(parts[0]));
      const payload = parseJson(b64urlToBytes(parts[1]));
      if (!header || !payload || header.alg !== "RS256" || typeof header.kid !== "string") return null;

      let jwk = (await keys(false)).find((k) => k.kid === header.kid);
      if (!jwk) jwk = (await keys(true)).find((k) => k.kid === header.kid); // key rotation
      if (!jwk || jwk.kty !== "RSA" || !jwk.n || !jwk.e) return null;

      const key = await crypto.subtle.importKey(
        "jwk", { kty: "RSA", n: jwk.n, e: jwk.e, alg: "RS256", ext: true },
        { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"],
      );
      const signed = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
      const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, b64urlToBytes(parts[2]), signed);
      if (!valid) return null;

      const nowSec = Math.floor(now().getTime() / 1000);
      const aud = payload.aud;
      const audOk = typeof aud === "string" ? aud === audience : Array.isArray(aud) && aud.includes(audience);
      if (payload.iss !== ISSUER || !audOk) return null;
      if (typeof payload.exp !== "number" || payload.exp <= nowSec) return null;
      if (typeof payload.nbf === "number" && payload.nbf > nowSec + 60) return null;

      const str = (k: string) => typeof payload[k] === "string" ? payload[k] as string : "";
      const claims: OidcClaims = {
        repository: str("repository"), ref: str("ref"), event_name: str("event_name"),
        job_workflow_ref: str("job_workflow_ref"), actor: str("actor"),
        repository_owner: str("repository_owner"), run_id: str("run_id"),
      };
      return Object.values(claims).every((v) => v.length > 0) ? claims : null;
    } catch {
      return null;
    }
  };
}

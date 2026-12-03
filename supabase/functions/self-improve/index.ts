import { adminClient, githubDispatcher, supabaseStore, userAuthenticator } from "./common.ts";
import { createHandler } from "./handler.ts";
import { createOidcVerifier } from "./oidc.ts";

const admin = adminClient();
const env = (n: string) => Deno.env.get(n);
const toHex = (buf: ArrayBuffer) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
const now = () => new Date();

Deno.serve(createHandler({
  env,
  store: supabaseStore(admin),
  authenticateUser: userAuthenticator(admin),
  verifyOidc: createOidcVerifier((url) => fetch(url), now),
  dispatch: githubDispatcher(env),
  sha256Hex: async (v) => toHex(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(v))),
  now,
}));

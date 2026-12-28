import { createClient } from "jsr:@supabase/supabase-js@2";

export interface AuthedUser {
  id: string;
  email?: string | null;
}

export function adminClient() {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new Error("Missing Supabase service environment");
  return createClient(url, key, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

export async function authenticate(
  req: Request,
  admin: ReturnType<typeof adminClient>,
): Promise<AuthedUser | null> {
  const auth = req.headers.get("authorization") ?? "";
  const match = /^Bearer\s+(.+)$/i.exec(auth.trim());
  if (!match || match[1].length < 16) return null;
  const { data, error } = await admin.auth.getUser(match[1]);
  if (error || !data?.user?.id) return null;
  return { id: data.user.id, email: data.user.email ?? null };
}

export function json(body: unknown, status = 200, extra: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      ...extra,
    },
  });
}

export function b64ToBytes(b64: string): Uint8Array {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export function bytesToB64(bytes: Uint8Array): string {
  let s = "";
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s);
}

export function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

export async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return bytesToHex(new Uint8Array(digest));
}

export function timingSafeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

/**
 * Encrypts a plaintext provider secret with AES-256-GCM using the server-only
 * JCIE_MASTER_KEY (32-byte base64 key). Never stores plaintext in the database.
 */
export async function encryptSecretEnvelope(plaintext: string): Promise<{
  ciphertext_b64: string;
  iv_b64: string;
  auth_tag_b64: string;
  key_version: number;
}> {
  const rawKey = Deno.env.get("JCIE_MASTER_KEY")?.trim();
  if (!rawKey) throw new Error("JCIE_MASTER_KEY is not configured");
  const keyBytes = b64ToBytes(rawKey);
  if (keyBytes.length !== 32) throw new Error("JCIE_MASTER_KEY must be 32 raw bytes (base64)");

  const key = await crypto.subtle.importKey("raw", keyBytes, { name: "AES-GCM" }, false, ["encrypt"]);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const encrypted = new Uint8Array(
    await crypto.subtle.encrypt({ name: "AES-GCM", iv, tagLength: 128 }, key, new TextEncoder().encode(plaintext)),
  );
  const tagStart = encrypted.length - 16;
  return {
    ciphertext_b64: bytesToB64(encrypted.slice(0, tagStart)),
    iv_b64: bytesToB64(iv),
    auth_tag_b64: bytesToB64(encrypted.slice(tagStart)),
    key_version: Number(Deno.env.get("JCIE_KEY_VERSION") ?? "1") || 1,
  };
}

export async function hmacSha256Hex(secret: string, message: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(message)));
  return bytesToHex(sig);
}

export function isValidHttpsUrl(raw: string): boolean {
  try {
    const u = new URL(raw);
    return u.protocol === "https:" && u.hostname.length > 0 && !u.username && !u.password;
  } catch {
    return false;
  }
}

export function sanitizeText(value: unknown, maxLen: number): string {
  if (typeof value !== "string") return "";
  return value.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, "").trim().slice(0, maxLen);
}

export const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

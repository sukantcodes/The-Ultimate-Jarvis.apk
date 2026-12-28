import { createClient } from "npm:@supabase/supabase-js@2.45.4";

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

export function clientIp(req: Request): string | null {
  const raw = req.headers.get("x-forwarded-for");
  if (!raw) return null;
  const parts = raw.split(",").map((s) => s.trim()).filter(Boolean);
  const last = parts.length > 0 ? parts[parts.length - 1] : "";
  if (/^[0-9a-fA-F:.]{2,45}$/.test(last)) return last;
  return null;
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

export async function isAccessBlocked(
  admin: ReturnType<typeof adminClient>,
  userId: string,
  req: Request,
): Promise<boolean> {
  const ip = clientIp(req);
  const checks = [
    admin.from("access_blocks").select("id").eq("block_type", "user").eq("target_value", userId).limit(1),
  ];
  if (ip) {
    checks.push(admin.from("access_blocks").select("id").eq("block_type", "ip").eq("target_value", ip).limit(1));
  }
  const results = await Promise.all(checks);
  return results.some((r) => Array.isArray(r.data) && r.data.length > 0);
}

export async function readBoundedJson(
  req: Request,
  maxBytes: number,
): Promise<{ ok: true; value: Record<string, unknown> } | { ok: false; status: number; error: string; message: string }> {
  const buf = new Uint8Array(await req.arrayBuffer());
  if (buf.byteLength === 0) {
    return { ok: false, status: 400, error: "empty_body", message: "Request body is empty." };
  }
  if (buf.byteLength > maxBytes) {
    return { ok: false, status: 413, error: "payload_too_large", message: "Request body exceeds size limit." };
  }
  try {
    const parsed = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(buf));
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      return { ok: false, status: 400, error: "bad_request", message: "Expected a JSON object." };
    }
    return { ok: true, value: parsed as Record<string, unknown> };
  } catch {
    return { ok: false, status: 400, error: "invalid_json", message: "Invalid UTF-8 JSON body." };
  }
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

export function failJson(error: string, message: string, status: number): Response {
  return json({ ok: false, error, message }, status);
}

export function b64ToBytes(b64: string): Uint8Array {
  if (!/^[A-Za-z0-9+/]*={0,2}$/.test(b64) || b64.length % 4 !== 0) {
    throw new Error("Invalid base64 encoding");
  }
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export function bytesToB64(bytes: Uint8Array): string {
  const chunkSize = 0x8000;
  const parts: string[] = [];
  for (let i = 0; i < bytes.length; i += chunkSize) {
    parts.push(String.fromCharCode(...bytes.subarray(i, i + chunkSize)));
  }
  return btoa(parts.join(""));
}

export function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

export async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return bytesToHex(new Uint8Array(digest));
}

export async function timingSafeEqual(a: string, b: string): Promise<boolean> {
  // Hash both sides to fixed 32-byte digests so comparison never leaks secret length.
  const [ha, hb] = await Promise.all([
    crypto.subtle.digest("SHA-256", new TextEncoder().encode(a)),
    crypto.subtle.digest("SHA-256", new TextEncoder().encode(b)),
  ]);
  const ba = new Uint8Array(ha);
  const bb = new Uint8Array(hb);
  let diff = 0;
  for (let i = 0; i < ba.length; i++) diff |= ba[i] ^ bb[i];
  return diff === 0;
}

export function parseKeyVersion(): number {
  const raw = Deno.env.get("JCIE_KEY_VERSION")?.trim();
  if (!raw) return 1;
  if (!/^[1-9][0-9]{0,4}$/.test(raw)) throw new Error("Invalid JCIE_KEY_VERSION");
  return Number(raw);
}

export function buildSecretAad(userId: string, connectorId: string | null, secretKind: string, keyVersion: number): Uint8Array {
  return new TextEncoder().encode(`${userId}|${connectorId ?? "global"}|${secretKind}|v${keyVersion}`);
}

/**
 * Encrypts a plaintext provider secret with AES-256-GCM + AAD bound to owner/connector/kind/version
 * using the server-only JCIE_MASTER_KEY (32-byte base64 key).
 */
export async function encryptSecretEnvelope(
  plaintext: string,
  aadContext: { userId: string; connectorId: string | null; secretKind: string },
): Promise<{
  ciphertext_b64: string;
  iv_b64: string;
  auth_tag_b64: string;
  key_version: number;
}> {
  const rawKey = Deno.env.get("JCIE_MASTER_KEY")?.trim();
  if (!rawKey) throw new Error("JCIE_MASTER_KEY is not configured");
  const keyBytes = b64ToBytes(rawKey);
  if (keyBytes.length !== 32) throw new Error("JCIE_MASTER_KEY must be 32 raw bytes (base64)");

  const keyVersion = parseKeyVersion();
  const key = await crypto.subtle.importKey(
    "raw",
    keyBytes.buffer.slice(keyBytes.byteOffset, keyBytes.byteOffset + keyBytes.byteLength) as ArrayBuffer,
    { name: "AES-GCM" },
    false,
    ["encrypt"],
  );
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const aad = buildSecretAad(aadContext.userId, aadContext.connectorId, aadContext.secretKind, keyVersion);
  const encrypted = new Uint8Array(
    await crypto.subtle.encrypt(
      {
        name: "AES-GCM",
        iv: iv.buffer.slice(iv.byteOffset, iv.byteOffset + iv.byteLength) as ArrayBuffer,
        additionalData: aad.buffer.slice(aad.byteOffset, aad.byteOffset + aad.byteLength) as ArrayBuffer,
        tagLength: 128,
      },
      key,
      new TextEncoder().encode(plaintext),
    ),
  );
  const tagStart = encrypted.length - 16;
  return {
    ciphertext_b64: bytesToB64(encrypted.slice(0, tagStart)),
    iv_b64: bytesToB64(iv),
    auth_tag_b64: bytesToB64(encrypted.slice(tagStart)),
    key_version: keyVersion,
  };
}

export async function decryptSecretEnvelope(
  envelope: { ciphertext_b64: string; iv_b64: string; auth_tag_b64: string; key_version: number },
  aadContext: { userId: string; connectorId: string | null; secretKind: string },
): Promise<string> {
  const rawKey = Deno.env.get("JCIE_MASTER_KEY")?.trim();
  if (!rawKey) throw new Error("JCIE_MASTER_KEY is not configured");
  const keyBytes = b64ToBytes(rawKey);
  if (keyBytes.length !== 32) throw new Error("JCIE_MASTER_KEY must be 32 raw bytes (base64)");

  const iv = b64ToBytes(envelope.iv_b64);
  const tag = b64ToBytes(envelope.auth_tag_b64);
  const ct = b64ToBytes(envelope.ciphertext_b64);
  if (iv.length !== 12 || tag.length !== 16) throw new Error("Invalid AES-GCM envelope dimensions");

  const combined = new Uint8Array(ct.length + tag.length);
  combined.set(ct, 0);
  combined.set(tag, ct.length);

  const key = await crypto.subtle.importKey(
    "raw",
    keyBytes.buffer.slice(keyBytes.byteOffset, keyBytes.byteOffset + keyBytes.byteLength) as ArrayBuffer,
    { name: "AES-GCM" },
    false,
    ["decrypt"],
  );
  const aad = buildSecretAad(aadContext.userId, aadContext.connectorId, aadContext.secretKind, envelope.key_version);
  const plain = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: iv.buffer.slice(iv.byteOffset, iv.byteOffset + iv.byteLength) as ArrayBuffer,
      additionalData: aad.buffer.slice(aad.byteOffset, aad.byteOffset + aad.byteLength) as ArrayBuffer,
      tagLength: 128,
    },
    key,
    combined.buffer.slice(combined.byteOffset, combined.byteOffset + combined.byteLength) as ArrayBuffer,
  );
  return new TextDecoder().decode(plain);
}

function isPrivateIpv4(host: string): boolean {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(host);
  if (!m) return false;
  const octets = m.slice(1).map(Number);
  if (octets.some((n) => n < 0 || n > 255)) return true;
  const [a, b] = octets;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT
  if (a === 169 && b === 254) return true; // link-local & cloud metadata
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 192 && b === 0) return true;
  if (a === 198 && (b === 18 || b === 19)) return true;
  if (a >= 224) return true; // multicast/reserved
  return false;
}

/**
 * Strict SSRF-safe public HTTPS origin validator for user-supplied bridge URLs.
 * Blocks loopback, RFC1918, cloud metadata, IPv6 literals, non-standard ports,
 * credentials, query strings, fragments, and ambiguous numeric/hex hosts.
 */
export function validatePublicHttpsOrigin(raw: string): { ok: true; origin: string; host: string } | { ok: false; reason: string } {
  let u: URL;
  try {
    u = new URL(raw.trim());
  } catch {
    return { ok: false, reason: "Invalid URL format." };
  }
  if (u.protocol !== "https:") return { ok: false, reason: "Bridge URL must use HTTPS." };
  if (u.username || u.password) return { ok: false, reason: "Embedded URL credentials are not allowed." };
  if (u.search || u.hash) return { ok: false, reason: "Query strings and fragments are not allowed on bridge URLs." };
  if (u.pathname !== "/" && u.pathname !== "") return { ok: false, reason: "Use the bridge origin URL without a sub-path." };
  if (u.port && u.port !== "443" && u.port !== "8443") {
    return { ok: false, reason: "Only standard HTTPS ports (443 or 8443) are permitted." };
  }

  const host = u.hostname.toLowerCase().replace(/\.+$/, "");
  if (!host || host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
    return { ok: false, reason: "Internal or loopback hostnames are blocked." };
  }
  if (host === "metadata.google.internal" || host === "metadata") {
    return { ok: false, reason: "Cloud metadata endpoints are blocked." };
  }
  if (host.startsWith("[") || host.includes(":")) {
    return { ok: false, reason: "Raw IPv6 literals are blocked; use a public DNS hostname." };
  }
  if (/^(0x[0-9a-f]+|\d+)$/i.test(host)) {
    return { ok: false, reason: "Numeric IP encodings are blocked." };
  }
  if (isPrivateIpv4(host)) {
    return { ok: false, reason: "Private, link-local, or reserved IPv4 addresses are blocked." };
  }
  if (!host.includes(".")) {
    return { ok: false, reason: "Hostname must be a fully qualified public domain." };
  }
  return { ok: true, origin: u.origin, host };
}

export async function bridgeFetch(
  origin: string,
  path: string,
  init: RequestInit,
  timeoutMs = 8000,
): Promise<Response> {
  const url = new URL(path, origin);
  return await fetch(url.toString(), {
    ...init,
    redirect: "manual",
    signal: AbortSignal.timeout(timeoutMs),
  });
}

export function sanitizeText(value: unknown, maxLen: number): string {
  if (typeof value !== "string") return "";
  return value.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, "").trim().slice(0, maxLen);
}

export function normalizeContactId(raw: string): string {
  const cleaned = raw.trim();
  if (!cleaned) return "";
  if (cleaned.includes("@")) {
    return cleaned.replace(/[^A-Za-z0-9@._-]/g, "").slice(0, 80);
  }
  return cleaned.replace(/[^\d]/g, "").slice(0, 20);
}

export function generateMcpToken(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  const b64url = bytesToB64(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  return `jmcp_${b64url}`;
}

export function maskIdentifier(value: string): string {
  if (value.length <= 4) return "****";
  return `***${value.slice(-4)}`;
}

export const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

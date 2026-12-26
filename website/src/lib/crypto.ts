import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";

// Unambiguous Base32 alphabet (omits 0, O, 1, I, L to avoid typing mistakes on mobile).
const KEY_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
export const KEY_BRAND_PREFIX = "JRV-PRO";

/** Generates a cryptographically strong manual Pro activation key: JRV-PRO-XXXX-XXXX-XXXX. */
export function generateActivationKey(): string {
  const bytes = randomBytes(12);
  let chars = "";
  for (let i = 0; i < 12; i++) {
    chars += KEY_ALPHABET[bytes[i] % KEY_ALPHABET.length];
  }
  return `${KEY_BRAND_PREFIX}-${chars.slice(0, 4)}-${chars.slice(4, 8)}-${chars.slice(8, 12)}`;
}

/**
 * Normalizes user-entered activation keys (case, spaces, hyphens).
 * Returns null if the string doesn't match the valid JRV-PRO 12-char structure.
 */
export function normalizeActivationKey(raw: string): string | null {
  const compact = raw.trim().toUpperCase().replace(/[^A-Z0-9]/g, "");
  // Accept with or without the leading JRVPRO prefix.
  const body = compact.startsWith("JRVPRO") ? compact.slice(6) : compact;
  if (body.length !== 12) return null;
  for (const ch of body) {
    if (!KEY_ALPHABET.includes(ch)) return null;
  }
  return `${KEY_BRAND_PREFIX}-${body.slice(0, 4)}-${body.slice(4, 8)}-${body.slice(8, 12)}`;
}

export function sha256Hex(input: string): string {
  return createHash("sha256").update(input, "utf8").digest("hex");
}

export function hashActivationKey(normalizedKey: string): string {
  return sha256Hex(`jarvis_key_v1:${normalizedKey}`);
}

export function maskActivationKey(normalizedKey: string): string {
  const tail = normalizedKey.slice(-4);
  return `${KEY_BRAND_PREFIX}-••••-••••-${tail}`;
}

export function randomToken(bytes = 32): string {
  return randomBytes(bytes).toString("base64url");
}

export function safeEqualHex(a: string, b: string): boolean {
  if (!a || !b || a.length !== b.length) return false;
  try {
    const ba = Buffer.from(a, "hex");
    const bb = Buffer.from(b, "hex");
    if (ba.length !== bb.length || ba.length === 0) return false;
    return timingSafeEqual(ba, bb);
  } catch {
    return false;
  }
}

export function safeEqualText(a: string, b: string): boolean {
  const ba = Buffer.from(a, "utf8");
  const bb = Buffer.from(b, "utf8");
  if (ba.length !== bb.length) return false;
  return timingSafeEqual(ba, bb);
}

/** HMAC-SHA256 signing helper for the Supabase ↔ Neon server-to-server bridge. */
export function signBridgePayload(secret: string, timestampSec: string, rawBody: string): string {
  return createHmac("sha256", secret).update(`${timestampSec}.${rawBody}`, "utf8").digest("hex");
}

export function verifyBridgeSignature(
  secret: string,
  timestampSec: string | null,
  signatureHex: string | null,
  rawBody: string,
  nowMs = Date.now(),
  maxSkewSec = 300
): boolean {
  if (!secret || !timestampSec || !signatureHex) return false;
  const ts = Number(timestampSec);
  if (!Number.isFinite(ts) || ts <= 0) return false;
  const nowSec = Math.floor(nowMs / 1000);
  if (Math.abs(nowSec - ts) > maxSkewSec) return false;
  const expected = signBridgePayload(secret, timestampSec, rawBody);
  return safeEqualHex(expected, signatureHex.trim().toLowerCase());
}

/** Signs an entitlement JSON payload for tamper-evident Android offline grace caching. */
export function signEntitlementSnapshot(payload: Record<string, unknown>, secret: string): string | null {
  if (!secret) return null;
  const encoded = Buffer.from(JSON.stringify(payload), "utf8").toString("base64url");
  const sig = createHmac("sha256", secret).update(encoded, "utf8").digest("base64url");
  return `${encoded}.${sig}`;
}

/**
 * Canonicalizes an email address (strips +tags & Gmail dots) and returns its SHA-256 hash.
 * Prevents unlimited trial farming while avoiding storing duplicate raw aliases.
 */
export function canonicalEmailHash(rawEmail: string): string {
  const trimmed = rawEmail.trim().toLowerCase();
  const atIdx = trimmed.indexOf("@");
  if (atIdx <= 0) return sha256Hex(`email:${trimmed}`);
  let local = trimmed.slice(0, atIdx);
  let domain = trimmed.slice(atIdx + 1);
  if (domain === "googlemail.com") domain = "gmail.com";
  const plusIdx = local.indexOf("+");
  if (plusIdx > 0) local = local.slice(0, plusIdx);
  if (domain === "gmail.com") local = local.replaceAll(".", "");
  return sha256Hex(`email_v1:${local}@${domain}`);
}

/** Optional AES-256-GCM encryption for storing admin-retrievable key plaintext when a secret is configured. */
export function encryptSecretField(plaintext: string, secret: string): string | null {
  if (!secret || secret.length < 16) return null;
  const key = createHash("sha256").update(`enc_v1:${secret}`, "utf8").digest();
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  const enc = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  return `v1:${iv.toString("base64url")}:${tag.toString("base64url")}:${enc.toString("base64url")}`;
}

export function decryptSecretField(blob: string | null | undefined, secret: string): string | null {
  if (!blob || !secret || secret.length < 16 || !blob.startsWith("v1:")) return null;
  const parts = blob.split(":");
  if (parts.length !== 4) return null;
  try {
    const key = createHash("sha256").update(`enc_v1:${secret}`, "utf8").digest();
    const iv = Buffer.from(parts[1], "base64url");
    const tag = Buffer.from(parts[2], "base64url");
    const data = Buffer.from(parts[3], "base64url");
    const decipher = createDecipheriv("aes-256-gcm", key, iv);
    decipher.setAuthTag(tag);
    return Buffer.concat([decipher.update(data), decipher.final()]).toString("utf8");
  } catch {
    return null;
  }
}

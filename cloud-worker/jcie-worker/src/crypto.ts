import crypto from "node:crypto";

export interface SecretEnvelope {
  ciphertext_b64: string;
  iv_b64: string;
  auth_tag_b64: string;
  key_version: number;
}

export interface SecretAadContext {
  userId: string;
  connectorId: string | null;
  secretKind: string;
}

function decodeCanonicalBase64(b64: string): Buffer {
  if (!/^[A-Za-z0-9+/]*={0,2}$/.test(b64) || b64.length % 4 !== 0) {
    throw new Error("Invalid base64 encoding");
  }
  return Buffer.from(b64, "base64");
}

function getMasterKey(): Buffer {
  const raw = process.env.JCIE_MASTER_KEY?.trim();
  if (!raw) throw new Error("JCIE_MASTER_KEY is not configured");
  const key = decodeCanonicalBase64(raw);
  if (key.length !== 32) throw new Error("JCIE_MASTER_KEY must decode to 32 bytes");
  return key;
}

function getKeyVersion(): number {
  const raw = process.env.JCIE_KEY_VERSION?.trim();
  if (!raw) return 1;
  if (!/^[1-9][0-9]{0,4}$/.test(raw)) throw new Error("Invalid JCIE_KEY_VERSION");
  return Number(raw);
}

export function buildSecretAad(ctx: SecretAadContext, keyVersion: number): Buffer {
  return Buffer.from(`${ctx.userId}|${ctx.connectorId ?? "global"}|${ctx.secretKind}|v${keyVersion}`, "utf8");
}

export function encryptEnvelope(plaintext: string, aadCtx: SecretAadContext): SecretEnvelope {
  const key = getMasterKey();
  const keyVersion = getKeyVersion();
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  cipher.setAAD(buildSecretAad(aadCtx, keyVersion));
  const ciphertext = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  const authTag = cipher.getAuthTag();
  return {
    ciphertext_b64: ciphertext.toString("base64"),
    iv_b64: iv.toString("base64"),
    auth_tag_b64: authTag.toString("base64"),
    key_version: keyVersion,
  };
}

export function decryptEnvelope(env: SecretEnvelope, aadCtx: SecretAadContext): string {
  const key = getMasterKey();
  const iv = decodeCanonicalBase64(env.iv_b64);
  const tag = decodeCanonicalBase64(env.auth_tag_b64);
  const ciphertext = decodeCanonicalBase64(env.ciphertext_b64);
  if (iv.length !== 12 || tag.length !== 16) {
    throw new Error("Invalid AES-GCM envelope dimensions");
  }
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAAD(buildSecretAad(aadCtx, env.key_version));
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ciphertext), decipher.final()]).toString("utf8");
}

export function sha256Hex(value: string): string {
  return crypto.createHash("sha256").update(value, "utf8").digest("hex");
}

export function timingSafeTokenEqual(a: string, b: string): boolean {
  // Compare fixed 32-byte SHA-256 digests so timing never leaks secret length.
  const digestA = crypto.createHash("sha256").update(a, "utf8").digest();
  const digestB = crypto.createHash("sha256").update(b, "utf8").digest();
  return crypto.timingSafeEqual(digestA, digestB);
}

export function verifyBridgeSignature(secret: string, timestamp: string, rawBody: Buffer, sigHeader: string): boolean {
  if (!secret || !/^\d{9,12}$/.test(timestamp)) return false;
  const ageSec = Math.abs(Math.floor(Date.now() / 1000) - Number(timestamp));
  if (ageSec > 300) return false;
  if (!sigHeader.toLowerCase().startsWith("sha256=")) return false;
  const mac = crypto.createHmac("sha256", secret);
  mac.update(timestamp);
  mac.update(".");
  mac.update(rawBody);
  const expected = `sha256=${mac.digest("hex")}`;
  return timingSafeTokenEqual(sigHeader.toLowerCase(), expected.toLowerCase());
}

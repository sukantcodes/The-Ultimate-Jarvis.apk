import crypto from "node:crypto";

export interface SecretEnvelope {
  ciphertext_b64: string;
  iv_b64: string;
  auth_tag_b64: string;
  key_version: number;
}

function getMasterKey(): Buffer {
  const raw = process.env.JCIE_MASTER_KEY?.trim();
  if (!raw) throw new Error("JCIE_MASTER_KEY is not configured");
  const key = Buffer.from(raw, "base64");
  if (key.length !== 32) throw new Error("JCIE_MASTER_KEY must decode to 32 bytes");
  return key;
}

export function encryptEnvelope(plaintext: string): SecretEnvelope {
  const key = getMasterKey();
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const ciphertext = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  const authTag = cipher.getAuthTag();
  return {
    ciphertext_b64: ciphertext.toString("base64"),
    iv_b64: iv.toString("base64"),
    auth_tag_b64: authTag.toString("base64"),
    key_version: Number(process.env.JCIE_KEY_VERSION ?? "1") || 1,
  };
}

export function decryptEnvelope(env: SecretEnvelope): string {
  const key = getMasterKey();
  const iv = Buffer.from(env.iv_b64, "base64");
  const tag = Buffer.from(env.auth_tag_b64, "base64");
  const ciphertext = Buffer.from(env.ciphertext_b64, "base64");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ciphertext), decipher.final()]).toString("utf8");
}

export function timingSafeTokenEqual(a: string, b: string): boolean {
  const bufA = Buffer.from(a, "utf8");
  const bufB = Buffer.from(b, "utf8");
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

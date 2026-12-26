import { generateActivationKey, hashActivationKey, maskActivationKey } from "./crypto";

export type ComputedKeyStatus = "active" | "paused" | "revoked" | "exhausted" | "expired";

export interface KeyStatusInput {
  status: string;
  redeemedCount: number;
  maxRedemptions: number;
  expiresAt: Date | string | null;
}

export function computeKeyStatus(input: KeyStatusInput, now = new Date()): ComputedKeyStatus {
  if (input.status === "revoked") return "revoked";
  if (input.status === "paused") return "paused";
  if (input.expiresAt) {
    const exp = input.expiresAt instanceof Date ? input.expiresAt : new Date(input.expiresAt);
    if (Number.isFinite(exp.getTime()) && exp.getTime() <= now.getTime()) return "expired";
  }
  if (input.redeemedCount >= input.maxRedemptions) return "exhausted";
  return "active";
}

export interface GeneratedKeyMaterial {
  plaintext: string;
  keyHash: string;
  keyPrefix: string;
}

export function generateKeyBatch(count: number): GeneratedKeyMaterial[] {
  const safeCount = Math.max(1, Math.min(100, Math.floor(count)));
  const seen = new Set<string>();
  const out: GeneratedKeyMaterial[] = [];
  while (out.length < safeCount) {
    const plaintext = generateActivationKey();
    if (seen.has(plaintext)) continue;
    seen.add(plaintext);
    out.push({
      plaintext,
      keyHash: hashActivationKey(plaintext),
      keyPrefix: maskActivationKey(plaintext),
    });
  }
  return out;
}

/** Prevents spreadsheet formula injection when exporting keys/logs to CSV. */
export function csvEscape(value: unknown): string {
  const raw = String(value ?? "");
  const neutralized = /^[=+\-@\t\r]/.test(raw) ? `'${raw}` : raw;
  return `"${neutralized.replaceAll('"', '""')}"`;
}

export function formatKeyBatchCsv(
  rows: Array<{
    key: string;
    label: string;
    batchId: string;
    duration: string;
    maxRedemptions: number;
    boundEmail: string;
    expiresAt: string;
  }>
): string {
  const header = ["Activation Key", "Label", "Batch ID", "Duration", "Max Uses", "Bound Email", "Redeem By"];
  const lines = [header.map(csvEscape).join(",")];
  for (const r of rows) {
    lines.push(
      [r.key, r.label, r.batchId, r.duration, r.maxRedemptions, r.boundEmail, r.expiresAt].map(csvEscape).join(",")
    );
  }
  return lines.join("\n");
}

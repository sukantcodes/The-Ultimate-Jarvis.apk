// Pure logic for the `pro-bridge` Supabase Edge Function.
// Shared cleanly between Deno (Supabase Edge) and Node 22+ unit tests.

export const ALLOWED_USER_ACTIONS = new Set([
  "plans",
  "status",
  "start_trial",
  "redeem_key",
  "preview_promo",
  "redeem_promo",
  "create_checkout",
  "register_device",
]);

export function parseCsvLower(raw: string | undefined): string[] {
  if (!raw) return [];
  return raw
    .split(",")
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean);
}

export function isPermanentOwner(
  userId: string,
  email: string | undefined | null,
  ownerEmailsEnv: string | undefined,
  ownerIdsEnv: string | undefined
): boolean {
  const uid = userId.trim().toLowerCase();
  if (uid && parseCsvLower(ownerIdsEnv).includes(uid)) return true;
  const em = (email ?? "").trim().toLowerCase();
  if (em && parseCsvLower(ownerEmailsEnv).includes(em)) return true;
  return false;
}

export interface EntitlementMirrorRow {
  plan_code?: unknown;
  status?: unknown;
  is_permanent?: unknown;
  current_period_end?: unknown;
  grace_until?: unknown;
}

/**
 * Applies the website entitlement policy to the read-only Supabase mirror used when Neon is
 * unreachable. Revoked/expired rows, and rows past period end + grace, are never Pro.
 */
export function isMirrorProActive(
  mirror: unknown,
  ownerPermanent: boolean,
  nowMs: number = Date.now(),
  graceHours: number = 72
): boolean {
  if (ownerPermanent) return true;
  if (!mirror || typeof mirror !== "object") return false;
  const row = mirror as EntitlementMirrorRow;
  if (row.plan_code !== "pro") return false;
  const status = typeof row.status === "string" ? row.status.toLowerCase() : "active";
  if (status === "revoked" || status === "expired") return false;
  if (row.is_permanent === true) return true;
  const endMs = typeof row.current_period_end === "string" ? Date.parse(row.current_period_end) : NaN;
  if (!Number.isFinite(endMs)) return false;
  if (endMs > nowMs) return true;
  if (status === "trialing") return false;
  const graceMs = typeof row.grace_until === "string" ? Date.parse(row.grace_until) : NaN;
  const graceEnd =
    Number.isFinite(graceMs) && graceMs > endMs
      ? graceMs
      : endMs + Math.max(0, Math.min(720, graceHours)) * 3_600_000;
  return graceEnd > nowMs;
}

export function extractBearer(header: string | null): string | null {
  if (!header) return null;
  const m = header.match(/^Bearer\s+(.+)$/i);
  const token = m?.[1]?.trim();
  return token && token.length >= 16 ? token : null;
}

/** Filters untrusted client JSON and injects verified auth identity server-side. */
export function buildBridgePayload(
  rawBody: Record<string, unknown>,
  authed: { id: string; email: string; displayName: string; emailVerified: boolean }
): { ok: true; payload: Record<string, unknown> } | { ok: false; error: string } {
  const action = typeof rawBody.action === "string" ? rawBody.action.trim() : "";
  if (!ALLOWED_USER_ACTIONS.has(action)) {
    return { ok: false, error: "invalid_action" };
  }

  // Never forward client-supplied userId, planCode, isPermanent, or actorId.
  const payload: Record<string, unknown> = {
    action,
    userId: authed.id,
    email: authed.email,
    displayName: authed.displayName,
    emailVerified: authed.emailVerified,
  };

  if (typeof rawBody.key === "string") payload.key = rawBody.key.trim().slice(0, 64);
  if (typeof rawBody.code === "string") payload.code = rawBody.code.trim().slice(0, 32);
  if (typeof rawBody.promoCode === "string") payload.promoCode = rawBody.promoCode.trim().slice(0, 32);
  if (typeof rawBody.installId === "string") payload.installId = rawBody.installId.trim().slice(0, 128);
  if (typeof rawBody.deviceLabel === "string") payload.deviceLabel = rawBody.deviceLabel.trim().slice(0, 120);
  if (typeof rawBody.appVersion === "string") payload.appVersion = rawBody.appVersion.trim().slice(0, 40);
  if (rawBody.interval === "month" || rawBody.interval === "year") payload.interval = rawBody.interval;
  if (rawBody.currency === "INR" || rawBody.currency === "USD") payload.currency = rawBody.currency;
  if (typeof rawBody.acceptedNoRefundPolicy === "boolean") {
    payload.acceptedNoRefundPolicy = rawBody.acceptedNoRefundPolicy;
  }

  return { ok: true, payload };
}

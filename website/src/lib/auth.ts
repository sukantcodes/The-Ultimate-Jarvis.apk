import bcrypt from "bcryptjs";
import { and, eq, gt, inArray, isNull, sql } from "drizzle-orm";
import { cookies } from "next/headers";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { getRuntimeConfig } from "./config";
import { randomToken, sha256Hex, verifyBridgeSignature } from "./crypto";

export const ADMIN_COOKIE_NAME = "jarvis_admin_session";
const ADMIN_SESSION_TTL_SEC = 30 * 60; // 30 minutes
const ADMIN_MAX_FAILURES = 5;
const ADMIN_LOCKOUT_SEC = 15 * 60; // 15 minutes

export interface AuthedSupabaseUser {
  id: string;
  email: string;
  displayName: string;
  avatarUrl: string;
  emailVerified: boolean;
}

export function extractBearer(req: Request): string | null {
  const header = req.headers.get("authorization");
  if (!header) return null;
  const m = header.match(/^Bearer\s+(.+)$/i);
  const tok = m?.[1]?.trim();
  return tok && tok.length >= 16 ? tok : null;
}

/**
 * Returns the IP that the hosting edge (Vercel) reports for the caller.
 * Vercel overwrites `x-forwarded-for` and adds `x-vercel-forwarded-for`, so client-supplied
 * values (including `cf-connecting-ip`) are not trusted for admin lockout keys.
 */
export function getClientIp(req: Request): string {
  const first = (value: string | null) => value?.split(",")[0]?.trim() || "";
  return (
    first(req.headers.get("x-vercel-forwarded-for")) ||
    req.headers.get("x-real-ip")?.trim() ||
    first(req.headers.get("x-forwarded-for")) ||
    "unknown"
  );
}

/**
 * Verifies the caller's Supabase Auth JWT directly against Supabase Auth `/auth/v1/user`.
 * Shares the exact same user identity as the Android app (zero duplicate accounts).
 */
export async function authenticateSupabaseRequest(req: Request): Promise<AuthedSupabaseUser | null> {
  const token = extractBearer(req);
  if (!token) return null;
  return verifySupabaseAccessToken(token);
}

export async function verifySupabaseAccessToken(token: string): Promise<AuthedSupabaseUser | null> {
  const cfg = getRuntimeConfig();
  if (!cfg.supabaseUrl || !cfg.supabasePublishableKey) return null;
  try {
    const res = await fetch(`${cfg.supabaseUrl}/auth/v1/user`, {
      method: "GET",
      headers: {
        apikey: cfg.supabasePublishableKey,
        Authorization: `Bearer ${token}`,
      },
      cache: "no-store",
    });
    if (!res.ok) return null;
    const data = (await res.json()) as Record<string, unknown>;
    const id = typeof data.id === "string" ? data.id : "";
    if (!id) return null;
    const email = typeof data.email === "string" ? data.email.trim().toLowerCase() : "";
    const meta = (data.user_metadata ?? {}) as Record<string, unknown>;
    const displayName =
      (typeof meta.full_name === "string" && meta.full_name) ||
      (typeof meta.name === "string" && meta.name) ||
      email.split("@")[0] ||
      "JARVIS Operator";
    const avatarUrl = typeof meta.avatar_url === "string" ? meta.avatar_url : "";
    const emailVerified = Boolean(data.email_confirmed_at || data.confirmed_at);
    return { id, email, displayName, avatarUrl, emailVerified };
  } catch {
    return null;
  }
}

export function isAllowedAdminIdentity(userId: string | null): boolean {
  const cfg = getRuntimeConfig();
  if (!cfg.ownerAdminUserIds || cfg.ownerAdminUserIds.length === 0) return true;
  if (!userId) return false;
  return cfg.ownerAdminUserIds.includes(userId.trim().toLowerCase());
}

/** Verifies an incoming HMAC-signed request from Supabase Edge Functions (`pro-bridge` / `owner-dashboard`). */
export function verifyIncomingBridge(req: Request, rawBody: string): boolean {
  const cfg = getRuntimeConfig();
  if (!cfg.bridgeHmacSecret) return false;
  return verifyBridgeSignature(
    cfg.bridgeHmacSecret,
    req.headers.get("x-jarvis-timestamp"),
    req.headers.get("x-jarvis-signature"),
    rawBody
  );
}

export async function loginAdminWithPassword(
  req: Request,
  password: string,
  ownerUserId = "env-owner"
): Promise<{ ok: true; token: string; expiresAt: string } | { ok: false; status: number; error: string }> {
  const cfg = getRuntimeConfig();
  if (!cfg.ownerAdminPasswordHash) {
    return { ok: false, status: 503, error: "Owner admin password hash is not configured on the server." };
  }
  if (!isDatabaseConfigured()) {
    return { ok: false, status: 503, error: "Neon database is not configured." };
  }
  if (!isAllowedAdminIdentity(ownerUserId === "env-owner" ? null : ownerUserId)) {
    return { ok: false, status: 401, error: "Access denied." };
  }

  const db = getDb();
  const ip = getClientIp(req);
  const lockKeys = [`ip:${ip}`, `owner:${ownerUserId}`];
  const now = new Date();

  const lockRows = await db
    .select()
    .from(schema.adminLockouts)
    .where(inArray(schema.adminLockouts.lockKey, lockKeys));
  for (const row of lockRows) {
    if (row.lockedUntil && row.lockedUntil.getTime() > now.getTime()) {
      return { ok: false, status: 429, error: "Too many failed attempts. Please wait and try again." };
    }
    if (row.lockedUntil && row.lockedUntil.getTime() <= now.getTime()) {
      // Lockout expired: clear the old failure count so the next failure starts again at 1.
      await db.delete(schema.adminLockouts).where(eq(schema.adminLockouts.lockKey, row.lockKey));
    }
  }

  const ok = password.length > 0 && password.length <= 128 && (await bcrypt.compare(password, cfg.ownerAdminPasswordHash));
  if (!ok) {
    const lockUntil = new Date(now.getTime() + ADMIN_LOCKOUT_SEC * 1000);
    for (const key of lockKeys) {
      await db
        .insert(schema.adminLockouts)
        .values({ lockKey: key, failures: 1, lockedUntil: null, updatedAt: now })
        .onConflictDoUpdate({
          target: schema.adminLockouts.lockKey,
          set: {
            failures: sql`${schema.adminLockouts.failures} + 1`,
            lockedUntil: sql`case when ${schema.adminLockouts.failures} + 1 >= ${ADMIN_MAX_FAILURES} then ${lockUntil.toISOString()}::timestamptz else null end`,
            updatedAt: now,
          },
        });
    }
    return { ok: false, status: 401, error: "Access denied." };
  }

  for (const key of lockKeys) {
    await db.delete(schema.adminLockouts).where(eq(schema.adminLockouts.lockKey, key));
  }

  const token = randomToken(32);
  const expiresAt = new Date(now.getTime() + ADMIN_SESSION_TTL_SEC * 1000);
  await db.insert(schema.adminSessions).values({
    tokenHash: sha256Hex(token),
    ownerUserId,
    expiresAt,
  });

  return { ok: true, token, expiresAt: expiresAt.toISOString() };
}

export async function requireAdminSession(req: Request): Promise<{ ownerUserId: string; sessionId: string } | null> {
  if (!isDatabaseConfigured()) return null;
  let token = req.headers.get("x-admin-session")?.trim() || "";
  if (!token) {
    const cookieStore = await cookies();
    token = cookieStore.get(ADMIN_COOKIE_NAME)?.value?.trim() || "";
  }
  if (token.length < 32 || token.length > 128) return null;

  const db = getDb();
  const [session] = await db
    .select()
    .from(schema.adminSessions)
    .where(
      and(
        eq(schema.adminSessions.tokenHash, sha256Hex(token)),
        isNull(schema.adminSessions.revokedAt),
        gt(schema.adminSessions.expiresAt, new Date())
      )
    );
  if (!session) return null;
  return { ownerUserId: session.ownerUserId, sessionId: session.id };
}

export async function revokeAdminSession(req: Request): Promise<void> {
  if (!isDatabaseConfigured()) return;
  let token = req.headers.get("x-admin-session")?.trim() || "";
  if (!token) {
    const cookieStore = await cookies();
    token = cookieStore.get(ADMIN_COOKIE_NAME)?.value?.trim() || "";
  }
  if (!token) return;
  const db = getDb();
  await db
    .update(schema.adminSessions)
    .set({ revokedAt: new Date() })
    .where(eq(schema.adminSessions.tokenHash, sha256Hex(token)));
}

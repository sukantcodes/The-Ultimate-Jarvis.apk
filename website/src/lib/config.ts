export interface RuntimeConfig {
  databaseUrl: string;
  supabaseUrl: string;
  supabasePublishableKey: string;
  supabaseServiceRoleKey: string;
  siteUrl: string;
  supportEmail: string;
  ownerPermanentProEmails: string[];
  ownerPermanentProUserIds: string[];
  ownerAdminPasswordHash: string;
  ownerAdminUserIds: string[] | null;
  bridgeHmacSecret: string;
  entitlementSigningSecret: string;
  resendApiKey: string;
  resendFromEmail: string;
  ownerAlertWebhookUrl: string;
  activePaymentProvider: string;
  paymentWebhookSecret: string;
}

function parseCsvLower(raw: string | undefined): string[] {
  if (!raw) return [];
  return raw
    .split(",")
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean);
}

export function getRuntimeConfig(): RuntimeConfig {
  const adminIdsRaw = process.env.OWNER_ADMIN_USER_IDS?.trim();
  const siteUrl = (process.env.JARVIS_SITE_URL || process.env.NEXT_PUBLIC_SITE_URL || "http://localhost:3000").replace(
    /\/+$/,
    ""
  );
  return {
    databaseUrl: process.env.DATABASE_URL?.trim() ?? "",
    supabaseUrl: (
      process.env.SUPABASE_URL ||
      process.env.NEXT_PUBLIC_SUPABASE_URL ||
      "https://yeggjbjcoaaoqntqyjdv.supabase.co"
    ).replace(/\/+$/, ""),
    supabasePublishableKey: (
      process.env.SUPABASE_PUBLISHABLE_KEY ||
      process.env.NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY ||
      ""
    ).trim(),
    supabaseServiceRoleKey: (process.env.SUPABASE_SERVICE_ROLE_KEY || "").trim(),
    siteUrl,
    supportEmail: (process.env.SUPPORT_EMAIL || "support@jarvis-assistant.example").trim(),
    ownerPermanentProEmails: parseCsvLower(process.env.OWNER_PERMANENT_PRO_EMAILS),
    ownerPermanentProUserIds: parseCsvLower(process.env.OWNER_PERMANENT_PRO_USER_IDS),
    ownerAdminPasswordHash: (process.env.OWNER_ADMIN_PASSWORD_HASH || "").trim(),
    ownerAdminUserIds: adminIdsRaw ? parseCsvLower(adminIdsRaw) : null,
    bridgeHmacSecret: (process.env.BRIDGE_HMAC_SECRET || "").trim(),
    entitlementSigningSecret: (
      process.env.ENTITLEMENT_SIGNING_SECRET ||
      process.env.BRIDGE_HMAC_SECRET ||
      ""
    ).trim(),
    resendApiKey: (process.env.RESEND_API_KEY || "").trim(),
    resendFromEmail: (process.env.RESEND_FROM_EMAIL || "JARVIS <noreply@jarvis-assistant.example>").trim(),
    ownerAlertWebhookUrl: (process.env.OWNER_ALERT_WEBHOOK_URL || "").trim(),
    activePaymentProvider: (process.env.ACTIVE_PAYMENT_PROVIDER || "pending_free_gateway").trim(),
    paymentWebhookSecret: (process.env.PAYMENT_WEBHOOK_SECRET || "").trim(),
  };
}

/**
 * Checks whether the given Supabase identity belongs to one of the owner's
 * permanent Pro accounts configured via environment variables (never hardcoded in repo).
 */
export function isPermanentOwnerAccount(
  userId: string,
  email: string | null | undefined,
  cfg: Pick<RuntimeConfig, "ownerPermanentProEmails" | "ownerPermanentProUserIds"> = getRuntimeConfig()
): boolean {
  const uid = userId.trim().toLowerCase();
  if (uid && cfg.ownerPermanentProUserIds.includes(uid)) return true;
  const em = (email ?? "").trim().toLowerCase();
  if (em && cfg.ownerPermanentProEmails.includes(em)) return true;
  return false;
}

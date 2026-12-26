import { and, desc, eq, gt, inArray, isNull, sql } from "drizzle-orm";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { getRuntimeConfig, isPermanentOwnerAccount } from "./config";
import {
  canonicalEmailHash,
  encryptSecretField,
  decryptSecretField,
  hashActivationKey,
  normalizeActivationKey,
  sha256Hex,
  signEntitlementSnapshot,
} from "./crypto";
import {
  computeStackedPeriodEnd,
  resolveEffectiveEntitlement,
  type FeatureGrant,
  type RawEntitlementRecord,
  type ResolvedEntitlement,
} from "./entitlements";
import { computeKeyStatus, formatKeyBatchCsv, generateKeyBatch } from "./keys";
import { sendOwnerAlert, sendTransactionalEmail } from "./notifications";
import { getPaymentProvider } from "./payments/provider";
import { applyPromoDiscount, type BillingInterval, type CurrencyCode } from "./pricing";
import { syncEntitlementToSupabase } from "./supabase-sync";

export class ServiceError extends Error {
  constructor(
    public code: string,
    message: string,
    public status = 400
  ) {
    super(message);
  }
}

export interface PublicPlanPayload {
  plans: Array<{
    code: "free" | "pro";
    name: string;
    tagline: string;
    description: string;
    prices: Array<{
      id: string;
      interval: BillingInterval;
      durationDays: number;
      currency: CurrencyCode;
      amountMinor: number;
      compareAtMinor: number | null;
    }>;
    features: FeatureGrant[];
  }>;
  config: {
    trialEnabled: boolean;
    trialDays: number;
    gracePeriodHours: number;
    checkoutEnabled: boolean;
    freeGatewayMode: string;
    announcementBanner: string;
    noRefundPolicyText: string;
    supportEmail: string;
  };
}

const DEFAULT_PUBLIC_CONFIG: PublicPlanPayload["config"] = {
  trialEnabled: true,
  trialDays: 7,
  gracePeriodHours: 72,
  checkoutEnabled: false,
  freeGatewayMode: "pending_free_gateway",
  announcementBanner: "",
  noRefundPolicyText:
    "Prepaid Pro passes are non-refundable after activation. Try every Pro feature free with the 7-day trial before purchasing.",
  supportEmail: "support@jarvis-assistant.example",
};

const DEFAULT_FEATURES_FREE: FeatureGrant[] = [
  { key: "voice.core", category: "Core (Always Free)", label: "Live Voice & Wake Word", description: "Real-time voice, offline Vosk wake word & hands-free mode", enabled: true, limitValue: null },
  { key: "chat.basic", category: "Core (Always Free)", label: "ChatBox & Basic Tools", description: "Full ChatBox, markdown responses & file previews", enabled: true, limitValue: null },
  { key: "phone.control", category: "Core (Always Free)", label: "Phone Control & Alarms", description: "Accessibility control, calling, WhatsApp, Blinkit, Rapido, Clock & Gallery", enabled: true, limitValue: null },
  { key: "ai.byok", category: "Core (Always Free)", label: "Unlimited BYOK API Keys", description: "Bring your own Gemini, Groq, OpenAI, Claude, DeepSeek or free presets", enabled: true, limitValue: null },
  { key: "ui.core_themes", category: "Core (Always Free)", label: "Core Themes & 3D Orbs", description: "Light, Dark, custom accents & standard WebGL orbs", enabled: true, limitValue: null },
  { key: "ai.byok_rotation", category: "AI & Power", label: "Multi-Key Auto Rotation", description: "Automatic key pool failover & latency-aware routing", enabled: false, limitValue: null },
  { key: "quota.daily", category: "AI & Power", label: "Daily Hosted Usage Quota", description: "Server-tracked OpenCode, ChatBox & Agents daily cap", enabled: true, limitValue: 100 },
  { key: "quota.monthly", category: "AI & Power", label: "Monthly Hosted Usage Quota", description: "Server-tracked OpenCode, ChatBox & Agents monthly cap", enabled: true, limitValue: 500 },
  { key: "agents.team_mode", category: "AI & Power", label: "Agent Team Mode Runs / Day", description: "Multi-agent board with parallel builders & reviewers", enabled: true, limitValue: 2 },
  { key: "voice.all_voices", category: "Voice & Persona", label: "All 30 Live Call Voices", description: "Standard voice set on Free; all 30 voices on Pro", enabled: false, limitValue: null },
  { key: "persona.pro_modes", category: "Voice & Persona", label: "Extended Companion Moods", description: "Extra Kyraa / Ultron moods & lifelong diary sync", enabled: false, limitValue: null },
  { key: "automation.max_rules", category: "Automation & Connectors", label: "Active Schedules & Rules", description: "Scheduled tasks & Automation Studio trigger rules", enabled: true, limitValue: 3 },
  { key: "mcp.max_connectors", category: "Automation & Connectors", label: "Connected MCP Apps", description: "81 built-in MCP apps plus custom MCP servers", enabled: true, limitValue: 5 },
  { key: "creation.pro_templates", category: "Creation & Sync", label: "Pro Export Templates", description: "Watermark-free Pro PPTX, PDF & website templates", enabled: false, limitValue: null },
  { key: "sync.cloud_backup", category: "Creation & Sync", label: "Cloud Sync & Backup", description: "Encrypted sync for Lifetime Skills & Neural Memory", enabled: false, limitValue: 3 },
  { key: "devices.max_paired", category: "Creation & Sync", label: "Paired Devices", description: "Signed-in Android devices sharing your account", enabled: true, limitValue: 1 },
  { key: "ui.pro_cosmetics", category: "Cosmetics", label: "Exclusive Pro Orbs & 4K Scenes", description: "Exclusive Pro orbs, 4K Daydream scenes & icon packs", enabled: false, limitValue: null },
  { key: "updates.early_access", category: "Perks", label: "Early-Access Beta Channel", description: "Beta builds & priority billing support", enabled: false, limitValue: null },
];

const DEFAULT_FEATURES_PRO: FeatureGrant[] = DEFAULT_FEATURES_FREE.map((f) => {
  switch (f.key) {
    case "quota.daily":
      return { ...f, enabled: true, limitValue: 1000 };
    case "quota.monthly":
      return { ...f, enabled: true, limitValue: 10000 };
    case "agents.team_mode":
      return { ...f, enabled: true, limitValue: 9999 };
    case "automation.max_rules":
      return { ...f, enabled: true, limitValue: 9999 };
    case "mcp.max_connectors":
      return { ...f, enabled: true, limitValue: 9999 };
    case "sync.cloud_backup":
      return { ...f, enabled: true, limitValue: 9999 };
    case "devices.max_paired":
      return { ...f, enabled: true, limitValue: 5 };
    default:
      return { ...f, enabled: true };
  }
});

export function getFallbackPublicPlans(): PublicPlanPayload {
  const cfg = getRuntimeConfig();
  return {
    plans: [
      {
        code: "free",
        name: "JARVIS Free",
        tagline: "Every basic feature, free forever",
        description:
          "Voice, wake word, ChatBox, phone control, core themes & orbs, local skills, and unlimited BYOK API keys — no credit card required.",
        prices: [
          { id: "free-mo-inr", interval: "month", durationDays: 30, currency: "INR", amountMinor: 0, compareAtMinor: null },
          { id: "free-yr-inr", interval: "year", durationDays: 365, currency: "INR", amountMinor: 0, compareAtMinor: null },
          { id: "free-mo-usd", interval: "month", durationDays: 30, currency: "USD", amountMinor: 0, compareAtMinor: null },
          { id: "free-yr-usd", interval: "year", durationDays: 365, currency: "USD", amountMinor: 0, compareAtMinor: null },
        ],
        features: DEFAULT_FEATURES_FREE,
      },
      {
        code: "pro",
        name: "JARVIS Pro",
        tagline: "Prepaid Power Pass — no auto-debit",
        description:
          "Expanded quotas, unlimited agent team runs, automations, MCP connectors, cloud sync, all 30 voices, exclusive Pro orbs & 4K scenes.",
        prices: [
          { id: "pro-mo-inr", interval: "month", durationDays: 30, currency: "INR", amountMinor: 19900, compareAtMinor: 29900 },
          { id: "pro-yr-inr", interval: "year", durationDays: 365, currency: "INR", amountMinor: 149900, compareAtMinor: 238800 },
          { id: "pro-mo-usd", interval: "month", durationDays: 30, currency: "USD", amountMinor: 499, compareAtMinor: 699 },
          { id: "pro-yr-usd", interval: "year", durationDays: 365, currency: "USD", amountMinor: 3999, compareAtMinor: 5988 },
        ],
        features: DEFAULT_FEATURES_PRO,
      },
    ],
    config: { ...DEFAULT_PUBLIC_CONFIG, supportEmail: cfg.supportEmail },
  };
}

export async function getPublicPlans(): Promise<PublicPlanPayload> {
  if (!isDatabaseConfigured()) return getFallbackPublicPlans();
  const db = getDb();
  const cfgRuntime = getRuntimeConfig();
  const [planRows, priceRows, featRows, cfgRows] = await Promise.all([
    db.select().from(schema.plans).where(eq(schema.plans.isActive, true)).orderBy(schema.plans.sortOrder),
    db.select().from(schema.planPrices).where(eq(schema.planPrices.isActive, true)),
    db.select().from(schema.planFeatures).orderBy(schema.planFeatures.sortOrder),
    db.select().from(schema.appConfig),
  ]);

  if (planRows.length === 0) return getFallbackPublicPlans();

  const cfgMap = new Map(cfgRows.map((r) => [r.key, r.valueJson]));
  const boolCfg = (k: string, fb: boolean) => (typeof cfgMap.get(k) === "boolean" ? (cfgMap.get(k) as boolean) : fb);
  const numCfg = (k: string, fb: number) => (typeof cfgMap.get(k) === "number" ? (cfgMap.get(k) as number) : fb);
  const strCfg = (k: string, fb: string) => (typeof cfgMap.get(k) === "string" ? (cfgMap.get(k) as string) : fb);

  return {
    plans: planRows.map((p) => ({
      code: p.code === "pro" ? "pro" : "free",
      name: p.name,
      tagline: p.tagline,
      description: p.description,
      prices: priceRows
        .filter((pr) => pr.planId === p.id)
        .map((pr) => ({
          id: pr.id,
          interval: pr.interval === "year" ? "year" : "month",
          durationDays: pr.durationDays,
          currency: pr.currency === "INR" ? "INR" : "USD",
          amountMinor: pr.amountMinor,
          compareAtMinor: pr.compareAtMinor,
        })),
      features: featRows
        .filter((f) => f.planId === p.id)
        .map((f) => ({
          key: f.featureKey,
          category: f.category,
          label: f.displayLabel,
          description: f.description,
          enabled: f.enabled,
          limitValue: f.limitValue,
        })),
    })),
    config: {
      trialEnabled: boolCfg("trial_enabled", DEFAULT_PUBLIC_CONFIG.trialEnabled),
      trialDays: Math.max(1, Math.min(30, numCfg("trial_days", DEFAULT_PUBLIC_CONFIG.trialDays))),
      gracePeriodHours: Math.max(0, Math.min(720, numCfg("grace_period_hours", DEFAULT_PUBLIC_CONFIG.gracePeriodHours))),
      checkoutEnabled: boolCfg("checkout_enabled", DEFAULT_PUBLIC_CONFIG.checkoutEnabled),
      freeGatewayMode: strCfg("free_gateway_mode", cfgRuntime.activePaymentProvider),
      announcementBanner: strCfg("announcement_banner", ""),
      noRefundPolicyText: strCfg("no_refund_policy_text", DEFAULT_PUBLIC_CONFIG.noRefundPolicyText),
      supportEmail: cfgRuntime.supportEmail,
    },
  };
}

export async function getPublicReleases() {
  if (!isDatabaseConfigured()) {
    return [
      {
        id: "seed-144",
        versionName: "1.8.8",
        versionCode: 144,
        channel: "stable",
        downloadUrl: "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/latest",
        sha256: "",
        sizeBytes: 0,
        minAndroidSdk: 26,
        changelogMd:
          "- Free AI provider presets, API key links & setup guides\n- 30-voice Live Call picker & direct hangup control\n- 81 MCP apps, live registry search & skills\n- Muse-style scheduled tasks & redesigned Updates\n- JARVIS Pro Prepaid Passes & Activation Keys ready",
        isLatest: true,
        publishedAt: new Date().toISOString(),
      },
    ];
  }
  const db = getDb();
  return db.select().from(schema.releases).orderBy(desc(schema.releases.versionCode)).limit(25);
}

/** Resolves a user's live entitlement, auto-persisting permanent Pro for the owner's two configured accounts. */
export async function getOrSyncUserEntitlement(params: {
  userId: string;
  email: string;
  displayName?: string;
}): Promise<{ entitlement: ResolvedEntitlement; signedToken: string | null }> {
  const cfg = getRuntimeConfig();
  const isOwnerPermanent = isPermanentOwnerAccount(params.userId, params.email, cfg);
  const catalog = await getPublicPlans();
  const freeFeatures = catalog.plans.find((p) => p.code === "free")?.features ?? DEFAULT_FEATURES_FREE;
  const proFeatures = catalog.plans.find((p) => p.code === "pro")?.features ?? DEFAULT_FEATURES_PRO;

  let record: RawEntitlementRecord | null = null;

  if (isDatabaseConfigured()) {
    const db = getDb();
    const [existing] = await db
      .select()
      .from(schema.entitlements)
      .where(eq(schema.entitlements.userId, params.userId));

    if (isOwnerPermanent) {
      if (!existing || !existing.isPermanent || existing.planCode !== "pro" || existing.source !== "owner_permanent") {
        const now = new Date();
        const [upserted] = await db
          .insert(schema.entitlements)
          .values({
            userId: params.userId,
            emailSnapshot: params.email,
            displayNameSnapshot: params.displayName ?? "",
            planCode: "pro",
            status: "active",
            billingInterval: "lifetime",
            source: "owner_permanent",
            isPermanent: true,
            isFounder: true,
            currentPeriodStart: now,
            currentPeriodEnd: null,
            note: "Owner permanent Pro account (configured via env allowlist)",
            version: existing ? existing.version + 1 : 1,
            updatedAt: now,
          })
          .onConflictDoUpdate({
            target: schema.entitlements.userId,
            set: {
              emailSnapshot: params.email,
              displayNameSnapshot: params.displayName ?? existing?.displayNameSnapshot ?? "",
              planCode: "pro",
              status: "active",
              billingInterval: "lifetime",
              source: "owner_permanent",
              isPermanent: true,
              isFounder: true,
              currentPeriodEnd: null,
              graceUntil: null,
              note: "Owner permanent Pro account (configured via env allowlist)",
              version: sql`${schema.entitlements.version} + 1`,
              updatedAt: now,
            },
          })
          .returning();
        record = upserted ?? null;
      } else {
        record = existing;
      }
    } else if (existing) {
      record = existing;
      if (params.email && existing.emailSnapshot !== params.email) {
        await db
          .update(schema.entitlements)
          .set({ emailSnapshot: params.email, displayNameSnapshot: params.displayName ?? existing.displayNameSnapshot })
          .where(eq(schema.entitlements.userId, params.userId));
      }
    } else {
      // Zero-initialized honest Free record
      const [created] = await db
        .insert(schema.entitlements)
        .values({
          userId: params.userId,
          emailSnapshot: params.email,
          displayNameSnapshot: params.displayName ?? "",
          planCode: "free",
          status: "active",
          source: "free",
          version: 1,
        })
        .onConflictDoNothing()
        .returning();
      record = created ?? null;
    }
  }

  const resolved = resolveEffectiveEntitlement({
    record,
    userId: params.userId,
    email: params.email,
    isPermanentOwner: isOwnerPermanent,
    trialEnabled: catalog.config.trialEnabled,
    gracePeriodHours: catalog.config.gracePeriodHours,
    freeFeatures,
    proFeatures,
  });

  const signedToken = signEntitlementSnapshot(
    {
      uid: resolved.userId,
      plan: resolved.planCode,
      status: resolved.status,
      perm: resolved.isPermanent,
      founder: resolved.isFounder,
      end: resolved.currentPeriodEnd,
      grace: resolved.graceUntil,
      daily: resolved.dailyQuota,
      monthly: resolved.monthlyQuota,
      ver: resolved.version,
      iat: Math.floor(Date.now() / 1000),
    },
    cfg.entitlementSigningSecret
  );

  // Best-effort sync to Supabase mirror + usage limits
  void syncEntitlementToSupabase(resolved);

  return { entitlement: resolved, signedToken };
}

/** Starts a one-time 7-day Pro free trial with privacy-safe anti-abuse checks. */
export async function startFreeTrial(params: {
  userId: string;
  email: string;
  emailVerified: boolean;
  installId?: string;
}): Promise<ResolvedEntitlement> {
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Neon database is not configured.", 503);
  if (!params.emailVerified) {
    throw new ServiceError("email_not_verified", "Please verify your email address before starting the free trial.", 403);
  }
  const catalog = await getPublicPlans();
  if (!catalog.config.trialEnabled) {
    throw new ServiceError("trial_disabled", "Free trials are currently paused by the administrator.", 403);
  }
  if (isPermanentOwnerAccount(params.userId, params.email)) {
    return (await getOrSyncUserEntitlement(params)).entitlement;
  }

  const emailHash = canonicalEmailHash(params.email);
  const installHash = params.installId ? sha256Hex(`trial_dev_v1:${params.installId}`) : "";
  const trialDays = catalog.config.trialDays;
  const db = getDb();

  await db.transaction(async (tx) => {
    const [existingEnt] = await tx
      .select()
      .from(schema.entitlements)
      .where(eq(schema.entitlements.userId, params.userId))
      .for("update");

    if (existingEnt?.trialUsedAt) {
      throw new ServiceError("trial_already_used", "This account has already used its free trial.", 409);
    }
    if (existingEnt?.planCode === "pro" && existingEnt.isPermanent) {
      throw new ServiceError("already_permanent", "This account already has permanent Pro access.", 409);
    }
    if (
      existingEnt?.planCode === "pro" &&
      existingEnt.currentPeriodEnd &&
      existingEnt.currentPeriodEnd.getTime() > Date.now()
    ) {
      throw new ServiceError("already_pro", "You already have an active Pro pass.", 409);
    }

    const [emailClaim] = await tx
      .select()
      .from(schema.trialClaims)
      .where(eq(schema.trialClaims.emailHashSha256, emailHash))
      .limit(1);
    if (emailClaim) {
      throw new ServiceError("trial_already_used", "A free trial was already claimed for this email.", 409);
    }

    if (installHash) {
      const cutoff = new Date(Date.now() - 180 * 86_400_000);
      const [devClaim] = await tx
        .select()
        .from(schema.trialClaims)
        .where(and(eq(schema.trialClaims.installIdHashSha256, installHash), gt(schema.trialClaims.claimedAt, cutoff)))
        .limit(1);
      if (devClaim) {
        throw new ServiceError(
          "device_trial_limit",
          "A free trial was already started recently on this device.",
          409
        );
      }
    }

    const now = new Date();
    const end = new Date(now.getTime() + trialDays * 86_400_000);

    const claimed = await tx
      .insert(schema.trialClaims)
      .values({
        userId: params.userId,
        emailHashSha256: emailHash,
        installIdHashSha256: installHash,
        claimedAt: now,
      })
      .onConflictDoNothing()
      .returning({ id: schema.trialClaims.id });
    if (claimed.length === 0) {
      throw new ServiceError("trial_already_used", "A free trial was already claimed for this email.", 409);
    }

    await tx
      .insert(schema.entitlements)
      .values({
        userId: params.userId,
        emailSnapshot: params.email,
        planCode: "pro",
        status: "trialing",
        billingInterval: "custom",
        source: "trial",
        currentPeriodStart: now,
        currentPeriodEnd: end,
        trialUsedAt: now,
        version: existingEnt ? existingEnt.version + 1 : 1,
        updatedAt: now,
      })
      .onConflictDoUpdate({
        target: schema.entitlements.userId,
        set: {
          planCode: "pro",
          status: "trialing",
          billingInterval: "custom",
          source: "trial",
          currentPeriodStart: now,
          currentPeriodEnd: end,
          trialUsedAt: now,
          cancelAtPeriodEnd: false,
          version: sql`${schema.entitlements.version} + 1`,
          updatedAt: now,
        },
      });

    await tx.insert(schema.entitlementEvents).values({
      userId: params.userId,
      eventType: "trial_started",
      actorType: "user",
      actorId: params.userId,
      newState: { planCode: "pro", status: "trialing", trialDays, end: end.toISOString() },
      reason: `${trialDays}-day free trial activated`,
      idempotencyKey: `trial:${params.userId}`,
    });
  });

  const { entitlement } = await getOrSyncUserEntitlement(params);
  void sendOwnerAlert("JARVIS Trial Started", [`Email: ${params.email}`, `Days: ${trialDays}`]);
  void sendTransactionalEmail({
    userId: params.userId,
    to: params.email,
    subject: `Your ${trialDays}-day JARVIS Pro trial is active`,
    html: `<p>Welcome to JARVIS Pro! Your ${trialDays}-day free trial is now live with no auto-debit. Every basic feature stays free forever.</p>`,
    templateKey: "trial_started",
    dedupeKey: `trial_email:${params.userId}`,
  });
  return entitlement;
}

/**
 * Atomically redeems a manual Pro Activation Key (`JRV-PRO-XXXX-XXXX-XXXX`).
 * Uses PostgreSQL row-level locking (`FOR UPDATE`) so simultaneous requests can never double-redeem.
 */
export async function redeemActivationKey(params: {
  rawKey: string;
  userId: string;
  email: string;
  installId?: string;
}): Promise<{ entitlement: ResolvedEntitlement; message: string; grantedPermanent: boolean; grantedDays: number | null }> {
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Neon database is not configured.", 503);
  const normalized = normalizeActivationKey(params.rawKey);
  if (!normalized) {
    throw new ServiceError("invalid_key_format", "Please enter a valid JARVIS Pro key (JRV-PRO-XXXX-XXXX-XXXX).", 400);
  }
  const keyHash = hashActivationKey(normalized);
  const db = getDb();
  let grantedPermanent = false;
  let grantedDays: number | null = null;
  let keyLabel = "";

  await db.transaction(async (tx) => {
    const [keyRow] = await tx
      .select()
      .from(schema.activationKeys)
      .where(eq(schema.activationKeys.keyHash, keyHash))
      .for("update");

    if (!keyRow) {
      throw new ServiceError("key_not_found", "That activation key was not found. Please check for typos.", 404);
    }

    const computed = computeKeyStatus({
      status: keyRow.status,
      redeemedCount: keyRow.redeemedCount,
      maxRedemptions: keyRow.maxRedemptions,
      expiresAt: keyRow.expiresAt,
    });
    if (computed === "revoked") throw new ServiceError("key_revoked", "This activation key has been revoked.", 403);
    if (computed === "paused") throw new ServiceError("key_paused", "This activation key is temporarily paused.", 403);
    if (computed === "expired") throw new ServiceError("key_expired", "This activation key has expired.", 403);
    if (computed === "exhausted") {
      throw new ServiceError("key_exhausted", "This activation key has reached its maximum activations.", 409);
    }
    if (keyRow.boundEmail && keyRow.boundEmail.toLowerCase() !== params.email.toLowerCase()) {
      throw new ServiceError(
        "key_email_mismatch",
        "This activation key is locked to a different account email.",
        403
      );
    }

    const [dup] = await tx
      .select()
      .from(schema.activationKeyRedemptions)
      .where(
        and(
          eq(schema.activationKeyRedemptions.keyId, keyRow.id),
          eq(schema.activationKeyRedemptions.userId, params.userId)
        )
      )
      .limit(1);
    if (dup) {
      throw new ServiceError("key_already_used_by_user", "You have already redeemed this activation key.", 409);
    }

    const [existingEnt] = await tx
      .select()
      .from(schema.entitlements)
      .where(eq(schema.entitlements.userId, params.userId))
      .for("update");

    const now = new Date();
    const prevEnd = existingEnt?.currentPeriodEnd ?? null;
    grantedPermanent = keyRow.isLifetime || Boolean(existingEnt?.isPermanent);
    grantedDays = keyRow.isLifetime ? null : keyRow.durationDays ?? 30;
    keyLabel = keyRow.label || keyRow.keyPrefix;
    const newEnd = grantedPermanent ? null : computeStackedPeriodEnd(prevEnd, grantedDays!, now);

    await tx
      .update(schema.activationKeys)
      .set({
        redeemedCount: keyRow.redeemedCount + 1,
        updatedAt: now,
      })
      .where(eq(schema.activationKeys.id, keyRow.id));

    await tx.insert(schema.activationKeyRedemptions).values({
      keyId: keyRow.id,
      userId: params.userId,
      emailSnapshot: params.email,
      installId: params.installId ?? "",
      grantedDays: keyRow.isLifetime ? null : keyRow.durationDays ?? 30,
      grantedPermanent: keyRow.isLifetime,
      previousPeriodEnd: prevEnd,
      newPeriodEnd: newEnd,
      redeemedAt: now,
    });

    await tx
      .insert(schema.entitlements)
      .values({
        userId: params.userId,
        emailSnapshot: params.email,
        planCode: "pro",
        status: "active",
        billingInterval: grantedPermanent ? "lifetime" : "custom",
        source: existingEnt?.source === "owner_permanent" ? "owner_permanent" : "activation_key",
        sourceRef: keyRow.id,
        isPermanent: grantedPermanent,
        isFounder: keyRow.grantsFounderBadge || Boolean(existingEnt?.isFounder),
        currentPeriodStart: existingEnt?.currentPeriodStart ?? now,
        currentPeriodEnd: newEnd,
        graceUntil: null,
        cancelAtPeriodEnd: false,
        note: `Activated key ${keyRow.keyPrefix}`,
        version: existingEnt ? existingEnt.version + 1 : 1,
        updatedAt: now,
      })
      .onConflictDoUpdate({
        target: schema.entitlements.userId,
        set: {
          emailSnapshot: params.email,
          planCode: "pro",
          status: "active",
          billingInterval: grantedPermanent ? "lifetime" : existingEnt?.billingInterval ?? "custom",
          source: existingEnt?.source === "owner_permanent" ? "owner_permanent" : "activation_key",
          sourceRef: keyRow.id,
          isPermanent: grantedPermanent,
          isFounder: keyRow.grantsFounderBadge || Boolean(existingEnt?.isFounder),
          currentPeriodEnd: newEnd,
          graceUntil: null,
          cancelAtPeriodEnd: false,
          note: `Activated key ${keyRow.keyPrefix}`,
          version: sql`${schema.entitlements.version} + 1`,
          updatedAt: now,
        },
      });

    await tx.insert(schema.entitlementEvents).values({
      userId: params.userId,
      eventType: "activation_key_redeemed",
      actorType: "user",
      actorId: params.userId,
      previousState: existingEnt ? { planCode: existingEnt.planCode, end: existingEnt.currentPeriodEnd } : null,
      newState: { planCode: "pro", keyId: keyRow.id, permanent: grantedPermanent, end: newEnd?.toISOString() ?? null },
      reason: `Key ${keyRow.keyPrefix} redeemed`,
      idempotencyKey: `key:${keyRow.id}:${params.userId}`,
    });
  });

  const { entitlement } = await getOrSyncUserEntitlement(params);
  const message = grantedPermanent
    ? "Lifetime JARVIS Pro activated permanently!"
    : `JARVIS Pro activated! Added ${grantedDays} days to your account.`;
  void sendOwnerAlert("JARVIS Pro Key Redeemed", [
    `Key: ${keyLabel}`,
    `Email: ${params.email}`,
    `Grant: ${grantedPermanent ? "LIFETIME" : `${grantedDays} days`}`,
  ]);
  return { entitlement, message, grantedPermanent, grantedDays };
}

/** Previews a promo code discount against a selected Prepaid Pass plan. */
export async function previewPromoCode(params: {
  code: string;
  interval: BillingInterval;
  currency: CurrencyCode;
}) {
  const catalog = await getPublicPlans();
  const proPlan = catalog.plans.find((p) => p.code === "pro");
  const price = proPlan?.prices.find((p) => p.interval === params.interval && p.currency === params.currency);
  if (!price) throw new ServiceError("price_not_found", "Selected plan pricing was not found.", 404);
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Database not configured.", 503);

  const normalized = params.code.trim().toUpperCase();
  const db = getDb();
  const [promo] = await db.select().from(schema.promoCodes).where(eq(schema.promoCodes.code, normalized));
  if (!promo || !promo.isActive) {
    throw new ServiceError("promo_invalid", "That promo code is invalid or inactive.", 404);
  }
  if (promo.expiresAt && promo.expiresAt.getTime() <= Date.now()) {
    throw new ServiceError("promo_expired", "That promo code has expired.", 403);
  }
  if (promo.maxRedemptions !== null && promo.redeemedCount >= promo.maxRedemptions) {
    throw new ServiceError("promo_exhausted", "That promo code has reached its redemption limit.", 409);
  }

  const math = applyPromoDiscount({
    subtotalMinor: price.amountMinor,
    interval: params.interval,
    currency: params.currency,
    grantType: promo.grantType as "percent_off" | "fixed_off" | "free_days",
    discountValue: promo.discountValue,
    promoCurrency: promo.currency,
    stackableWithYearly: promo.stackableWithYearly,
  });
  if (!math.allowed) throw new ServiceError("promo_not_applicable", math.reason ?? "Promo cannot be applied.", 400);

  return {
    code: promo.code,
    description: promo.description,
    grantType: promo.grantType,
    subtotalMinor: price.amountMinor,
    discountMinor: math.discountMinor,
    totalMinor: math.totalMinor,
    freeDays: math.freeDays,
    currency: params.currency,
  };
}

/** Redeems a `free_days` promo code atomically (stacks days onto active Pro). */
export async function redeemFreeDaysPromo(params: { code: string; userId: string; email: string }) {
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Database not configured.", 503);
  const normalized = params.code.trim().toUpperCase();
  const db = getDb();
  let addedDays = 0;

  await db.transaction(async (tx) => {
    const [promo] = await tx
      .select()
      .from(schema.promoCodes)
      .where(eq(schema.promoCodes.code, normalized))
      .for("update");
    if (!promo || !promo.isActive) throw new ServiceError("promo_invalid", "Promo code is invalid or inactive.", 404);
    if (promo.grantType !== "free_days") {
      throw new ServiceError("promo_checkout_only", "Use this discount code during checkout.", 400);
    }
    if (promo.expiresAt && promo.expiresAt.getTime() <= Date.now()) {
      throw new ServiceError("promo_expired", "Promo code has expired.", 403);
    }
    if (promo.maxRedemptions !== null && promo.redeemedCount >= promo.maxRedemptions) {
      throw new ServiceError("promo_exhausted", "Promo code usage limit reached.", 409);
    }

    const [dup] = await tx
      .select()
      .from(schema.promoRedemptions)
      .where(and(eq(schema.promoRedemptions.promoCode, promo.code), eq(schema.promoRedemptions.userId, params.userId)));
    if (dup) throw new ServiceError("promo_already_used", "You have already redeemed this promo code.", 409);

    const [ent] = await tx
      .select()
      .from(schema.entitlements)
      .where(eq(schema.entitlements.userId, params.userId))
      .for("update");

    addedDays = Math.max(1, Math.min(3650, promo.discountValue));
    const now = new Date();
    const isPerm = Boolean(ent?.isPermanent);
    const newEnd = isPerm ? null : computeStackedPeriodEnd(ent?.currentPeriodEnd ?? null, addedDays, now);

    await tx
      .update(schema.promoCodes)
      .set({ redeemedCount: promo.redeemedCount + 1 })
      .where(eq(schema.promoCodes.code, promo.code));
    await tx.insert(schema.promoRedemptions).values({ promoCode: promo.code, userId: params.userId, redeemedAt: now });
    await tx
      .insert(schema.entitlements)
      .values({
        userId: params.userId,
        emailSnapshot: params.email,
        planCode: "pro",
        status: "active",
        billingInterval: isPerm ? "lifetime" : "custom",
        source: isPerm ? ent!.source : "promo",
        sourceRef: promo.code,
        isPermanent: isPerm,
        currentPeriodStart: ent?.currentPeriodStart ?? now,
        currentPeriodEnd: newEnd,
        version: ent ? ent.version + 1 : 1,
        updatedAt: now,
      })
      .onConflictDoUpdate({
        target: schema.entitlements.userId,
        set: {
          planCode: "pro",
          status: "active",
          source: ent?.source === "owner_permanent" ? "owner_permanent" : "promo",
          sourceRef: promo.code,
          isPermanent: isPerm,
          currentPeriodEnd: newEnd,
          graceUntil: null,
          version: sql`${schema.entitlements.version} + 1`,
          updatedAt: now,
        },
      });
    await tx.insert(schema.entitlementEvents).values({
      userId: params.userId,
      eventType: "promo_redeemed",
      actorType: "user",
      actorId: params.userId,
      newState: { code: promo.code, addedDays, end: newEnd?.toISOString() ?? null },
      reason: `Promo ${promo.code} redeemed`,
      idempotencyKey: `promo:${promo.code}:${params.userId}`,
    });
  });

  const { entitlement } = await getOrSyncUserEntitlement(params);
  return { entitlement, addedDays, message: `Added ${addedDays} Pro days via ${normalized}!` };
}

/** Creates a gateway-agnostic Prepaid Pass order (Phase 5 free gateway plugs straight into PaymentProvider). */
export async function createCheckoutOrder(params: {
  userId: string;
  email: string;
  interval: BillingInterval;
  currency: CurrencyCode;
  promoCode?: string;
  acceptedNoRefundPolicy: boolean;
}) {
  if (!params.acceptedNoRefundPolicy) {
    throw new ServiceError("policy_required", "Please confirm the no-refund policy before continuing.", 400);
  }
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Database not configured.", 503);

  const catalog = await getPublicPlans();
  const proPlan = catalog.plans.find((p) => p.code === "pro");
  const price = proPlan?.prices.find((p) => p.interval === params.interval && p.currency === params.currency);
  if (!price) throw new ServiceError("price_not_found", "Selected plan price not found.", 404);

  let subtotal = price.amountMinor;
  let discount = 0;
  let total = subtotal;
  let appliedPromo: string | null = null;
  if (params.promoCode?.trim()) {
    const preview = await previewPromoCode({
      code: params.promoCode,
      interval: params.interval,
      currency: params.currency,
    });
    if (preview.grantType === "free_days") {
      throw new ServiceError("use_redeem", "Redeem free-days codes on your Account page.", 400);
    }
    subtotal = preview.subtotalMinor;
    discount = preview.discountMinor;
    total = preview.totalMinor;
    appliedPromo = preview.code;
  }

  const db = getDb();
  if (appliedPromo) {
    const [dupPromo] = await db
      .select()
      .from(schema.promoRedemptions)
      .where(and(eq(schema.promoRedemptions.promoCode, appliedPromo), eq(schema.promoRedemptions.userId, params.userId)))
      .limit(1);
    if (dupPromo) {
      throw new ServiceError("promo_already_used", "You have already used this promo code.", 409);
    }
  }
  const provider = getPaymentProvider(catalog.config.freeGatewayMode);
  const priceIdIsUuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(price.id);
  const [order] = await db
    .insert(schema.orders)
    .values({
      userId: params.userId,
      emailSnapshot: params.email,
      planPriceId: priceIdIsUuid ? price.id : null,
      planCode: "pro",
      interval: params.interval,
      durationDays: price.durationDays,
      promoCode: appliedPromo,
      subtotalMinor: subtotal,
      discountMinor: discount,
      totalMinor: total,
      currency: params.currency,
      providerCode: provider.code,
      status: "pending",
      acceptedNoRefundPolicy: true,
    })
    .returning();

  const cfg = getRuntimeConfig();
  const session = await provider.createCheckout({
    orderId: order.id,
    userId: params.userId,
    email: params.email,
    planCode: "pro",
    interval: params.interval,
    durationDays: price.durationDays,
    amountMinor: total,
    currency: params.currency,
    returnUrl: `${cfg.siteUrl}/account?order=${order.id}`,
  });

  await db
    .update(schema.orders)
    .set({
      providerOrderId: session.providerOrderId,
      status: session.status === "awaiting_verification" ? "awaiting_verification" : "pending",
      updatedAt: new Date(),
    })
    .where(eq(schema.orders.id, order.id));

  void sendOwnerAlert("JARVIS New Order Created", [
    `Order: ${order.id}`,
    `Email: ${params.email}`,
    `Plan: Pro ${params.interval} (${params.currency} ${(total / 100).toFixed(2)})`,
    `Status: ${session.status}`,
  ]);

  return { order, checkout: session };
}

export async function getUserBillingHistory(userId: string) {
  if (!isDatabaseConfigured()) return { orders: [], redemptions: [], devices: [] };
  const db = getDb();
  const [orders, redemptions, devices] = await Promise.all([
    db.select().from(schema.orders).where(eq(schema.orders.userId, userId)).orderBy(desc(schema.orders.createdAt)).limit(30),
    db
      .select({
        id: schema.activationKeyRedemptions.id,
        grantedDays: schema.activationKeyRedemptions.grantedDays,
        grantedPermanent: schema.activationKeyRedemptions.grantedPermanent,
        newPeriodEnd: schema.activationKeyRedemptions.newPeriodEnd,
        revokedAt: schema.activationKeyRedemptions.revokedAt,
        redeemedAt: schema.activationKeyRedemptions.redeemedAt,
        keyPrefix: schema.activationKeys.keyPrefix,
        label: schema.activationKeys.label,
      })
      .from(schema.activationKeyRedemptions)
      .innerJoin(schema.activationKeys, eq(schema.activationKeyRedemptions.keyId, schema.activationKeys.id))
      .where(eq(schema.activationKeyRedemptions.userId, userId))
      .orderBy(desc(schema.activationKeyRedemptions.redeemedAt))
      .limit(20),
    db
      .select()
      .from(schema.userDevices)
      .where(and(eq(schema.userDevices.userId, userId), isNull(schema.userDevices.revokedAt)))
      .orderBy(desc(schema.userDevices.lastSeenAt)),
  ]);
  return { orders, redemptions, devices };
}

export async function registerUserDevice(params: {
  userId: string;
  email: string;
  installId: string;
  deviceLabel: string;
  platform: "android" | "web";
  appVersion: string;
}) {
  if (!isDatabaseConfigured()) return { allowed: true, devices: [], maxDevices: 1 };
  const { entitlement } = await getOrSyncUserEntitlement(params);
  const db = getDb();
  return db.transaction(async (tx) => {
    // Serialize seat checks per account so two simultaneous registrations cannot both take the last seat.
    await tx
      .select({ userId: schema.entitlements.userId })
      .from(schema.entitlements)
      .where(eq(schema.entitlements.userId, params.userId))
      .for("update");
    const activeDevices = await tx
      .select()
      .from(schema.userDevices)
      .where(and(eq(schema.userDevices.userId, params.userId), isNull(schema.userDevices.revokedAt)));

    const alreadyRegistered = activeDevices.some((d) => d.installId === params.installId);
    if (!alreadyRegistered && activeDevices.length >= entitlement.maxDevices) {
      return {
        allowed: false,
        maxDevices: entitlement.maxDevices,
        devices: activeDevices,
        reason: `Device seat limit reached (${activeDevices.length}/${entitlement.maxDevices}). Remove an old device or upgrade to Pro.`,
      };
    }

    await tx
      .insert(schema.userDevices)
      .values({
        userId: params.userId,
        installId: params.installId,
        deviceLabel: params.deviceLabel,
        platform: params.platform,
        appVersion: params.appVersion,
        lastSeenAt: new Date(),
        revokedAt: null,
      })
      .onConflictDoUpdate({
        target: [schema.userDevices.userId, schema.userDevices.installId],
        set: {
          deviceLabel: params.deviceLabel,
          appVersion: params.appVersion,
          lastSeenAt: new Date(),
          revokedAt: null,
        },
      });

    const updated = await tx
      .select()
      .from(schema.userDevices)
      .where(and(eq(schema.userDevices.userId, params.userId), isNull(schema.userDevices.revokedAt)));
    return { allowed: true, maxDevices: entitlement.maxDevices, devices: updated };
  });
}

// ── OWNER ADMIN OPERATIONS ──────────────────────────────────────────────────────────────────────

export async function logAdminAction(actorId: string, action: string, targetType: string, targetId: string, details: Record<string, unknown>) {
  if (!isDatabaseConfigured()) return;
  const db = getDb();
  await db.insert(schema.adminAuditLog).values({ actorId, action, targetType, targetId, details });
}

export async function adminCreateActivationKeys(
  actorId: string,
  input: {
    count: number;
    label: string;
    notes: string;
    batchId: string;
    isLifetime: boolean;
    durationDays?: number | null;
    grantsFounderBadge: boolean;
    maxRedemptions: number;
    boundEmail?: string;
    expiresAt?: string;
  }
) {
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Neon database not configured.", 503);
  if (!input.isLifetime && (!input.durationDays || input.durationDays < 1)) {
    throw new ServiceError("duration_required", "Provide duration days or enable Lifetime.", 400);
  }
  const cfg = getRuntimeConfig();
  const db = getDb();
  const batchId = input.batchId.trim() || `BATCH-${new Date().toISOString().slice(0, 10).replaceAll("-", "")}-${Math.floor(Math.random() * 900 + 100)}`;
  const generated = generateKeyBatch(input.count);
  const expDate = input.expiresAt ? new Date(input.expiresAt) : null;
  const boundEmail = input.boundEmail?.trim().toLowerCase() || null;

  const values = generated.map((g) => ({
    keyHash: g.keyHash,
    keyPrefix: g.keyPrefix,
    keyPlaintextAdmin: encryptSecretField(g.plaintext, cfg.entitlementSigningSecret),
    batchId,
    label: input.label,
    notes: input.notes,
    planCode: "pro" as const,
    isLifetime: input.isLifetime,
    durationDays: input.isLifetime ? null : input.durationDays ?? 30,
    grantsFounderBadge: input.grantsFounderBadge,
    maxRedemptions: input.maxRedemptions,
    boundEmail,
    expiresAt: expDate,
    status: "active" as const,
    createdBy: actorId,
  }));

  const inserted = await db.insert(schema.activationKeys).values(values).returning();

  const revealed = inserted.map((row, idx) => ({
    id: row.id,
    key: generated[idx].plaintext,
    keyPrefix: row.keyPrefix,
    label: row.label,
    batchId: row.batchId,
    duration: row.isLifetime ? "LIFETIME" : `${row.durationDays} days`,
    maxRedemptions: row.maxRedemptions,
    boundEmail: row.boundEmail ?? "",
    expiresAt: row.expiresAt ? row.expiresAt.toISOString() : "",
  }));

  await logAdminAction(actorId, "keys.created", "activation_key_batch", batchId, {
    count: inserted.length,
    isLifetime: input.isLifetime,
    durationDays: input.durationDays ?? null,
    maxRedemptions: input.maxRedemptions,
    boundEmail,
  });

  return { batchId, keys: revealed, csv: formatKeyBatchCsv(revealed) };
}

export async function adminListActivationKeys(filter?: { status?: string; search?: string }) {
  if (!isDatabaseConfigured()) return [];
  const cfg = getRuntimeConfig();
  const db = getDb();
  const rows = await db.select().from(schema.activationKeys).orderBy(desc(schema.activationKeys.createdAt)).limit(300);
  const redemptions = await db
    .select()
    .from(schema.activationKeyRedemptions)
    .orderBy(desc(schema.activationKeyRedemptions.redeemedAt));

  const q = filter?.search?.trim().toLowerCase() ?? "";
  return rows
    .map((r) => {
      const computedStatus = computeKeyStatus({
        status: r.status,
        redeemedCount: r.redeemedCount,
        maxRedemptions: r.maxRedemptions,
        expiresAt: r.expiresAt,
      });
      const revealedKey = decryptSecretField(r.keyPlaintextAdmin, cfg.entitlementSigningSecret);
      return {
        ...r,
        keyPlaintextAdmin: undefined,
        revealedKey,
        computedStatus,
        redemptions: redemptions.filter((x) => x.keyId === r.id),
      };
    })
    .filter((item) => {
      if (filter?.status && filter.status !== "all" && item.computedStatus !== filter.status) return false;
      if (q) {
        const hay = `${item.keyPrefix} ${item.label} ${item.batchId} ${item.boundEmail ?? ""} ${item.notes}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });
}

export async function adminUpdateActivationKey(
  actorId: string,
  keyId: string,
  input: {
    action: "pause" | "resume" | "revoke" | "update";
    cascadeRevokeUsers?: boolean;
    label?: string;
    notes?: string;
    maxRedemptions?: number;
    expiresAt?: string | null;
    durationDays?: number | null;
  }
) {
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Neon database not configured.", 503);
  const db = getDb();
  const [existing] = await db.select().from(schema.activationKeys).where(eq(schema.activationKeys.id, keyId));
  if (!existing) throw new ServiceError("key_not_found", "Activation key not found.", 404);

  const now = new Date();
  if (input.action === "pause") {
    await db.update(schema.activationKeys).set({ status: "paused", updatedAt: now }).where(eq(schema.activationKeys.id, keyId));
  } else if (input.action === "resume") {
    if (existing.status === "revoked") {
      throw new ServiceError("cannot_resume_revoked", "Revoked keys cannot be resumed. Generate a new key.", 400);
    }
    await db.update(schema.activationKeys).set({ status: "active", updatedAt: now }).where(eq(schema.activationKeys.id, keyId));
  } else if (input.action === "revoke") {
    await db.transaction(async (tx) => {
      await tx.update(schema.activationKeys).set({ status: "revoked", updatedAt: now }).where(eq(schema.activationKeys.id, keyId));
      if (input.cascadeRevokeUsers) {
        const redemptions = await tx
          .select()
          .from(schema.activationKeyRedemptions)
          .where(and(eq(schema.activationKeyRedemptions.keyId, keyId), isNull(schema.activationKeyRedemptions.revokedAt)));
        for (const r of redemptions) {
          const [ent] = await tx
            .select()
            .from(schema.entitlements)
            .where(eq(schema.entitlements.userId, r.userId))
            .for("update");
          // Only clear the entitlement when it still comes from this key; newer keys, promos or gateways stay intact.
          if (ent && ent.source !== "owner_permanent" && ent.sourceRef === existing.id) {
            await tx
              .update(schema.entitlements)
              .set({
                planCode: "free",
                status: "revoked",
                isPermanent: false,
                currentPeriodEnd: now,
                note: `Revoked with key ${existing.keyPrefix}`,
                version: sql`${schema.entitlements.version} + 1`,
                updatedAt: now,
              })
              .where(eq(schema.entitlements.userId, r.userId));
            await tx.insert(schema.entitlementEvents).values({
              userId: r.userId,
              eventType: "key_cascade_revoked",
              actorType: "owner",
              actorId,
              reason: `Activation key ${existing.keyPrefix} revoked by owner`,
            });
          }
          await tx
            .update(schema.activationKeyRedemptions)
            .set({ revokedAt: now })
            .where(eq(schema.activationKeyRedemptions.id, r.id));
        }
      }
    });
  } else if (input.action === "update") {
    await db
      .update(schema.activationKeys)
      .set({
        label: input.label ?? existing.label,
        notes: input.notes ?? existing.notes,
        maxRedemptions: input.maxRedemptions ?? existing.maxRedemptions,
        expiresAt: input.expiresAt === undefined ? existing.expiresAt : input.expiresAt ? new Date(input.expiresAt) : null,
        durationDays: input.durationDays === undefined ? existing.durationDays : input.durationDays,
        updatedAt: now,
      })
      .where(eq(schema.activationKeys.id, keyId));
  }

  await logAdminAction(actorId, `key.${input.action}`, "activation_key", keyId, {
    keyPrefix: existing.keyPrefix,
    cascadeRevokeUsers: Boolean(input.cascadeRevokeUsers),
  });
  return { ok: true };
}

export async function adminMutateEntitlement(
  actorId: string,
  input: {
    action: "grant_days" | "grant_permanent" | "revoke" | "set_founder";
    userId: string;
    email?: string;
    durationDays?: number;
    isFounder?: boolean;
    reason: string;
  }
) {
  if (!isDatabaseConfigured()) throw new ServiceError("db_unavailable", "Neon database not configured.", 503);
  const db = getDb();
  const now = new Date();
  const [existing] = await db.select().from(schema.entitlements).where(eq(schema.entitlements.userId, input.userId));

  if (input.action === "revoke") {
    if (existing?.source === "owner_permanent" || isPermanentOwnerAccount(input.userId, existing?.emailSnapshot || input.email)) {
      throw new ServiceError("protected_owner", "Owner permanent Pro accounts are protected by environment configuration.", 403);
    }
    await db
      .update(schema.entitlements)
      .set({
        planCode: "free",
        status: "revoked",
        isPermanent: false,
        currentPeriodEnd: now,
        note: input.reason,
        version: sql`${schema.entitlements.version} + 1`,
        updatedAt: now,
      })
      .where(eq(schema.entitlements.userId, input.userId));
  } else if (input.action === "grant_permanent") {
    await db
      .insert(schema.entitlements)
      .values({
        userId: input.userId,
        emailSnapshot: input.email ?? "",
        planCode: "pro",
        status: "active",
        billingInterval: "lifetime",
        source: "owner_grant",
        isPermanent: true,
        isFounder: true,
        currentPeriodStart: now,
        currentPeriodEnd: null,
        note: input.reason,
        version: existing ? existing.version + 1 : 1,
        updatedAt: now,
      })
      .onConflictDoUpdate({
        target: schema.entitlements.userId,
        set: {
          planCode: "pro",
          status: "active",
          billingInterval: "lifetime",
          source: existing?.source === "owner_permanent" ? "owner_permanent" : "owner_grant",
          isPermanent: true,
          isFounder: true,
          currentPeriodEnd: null,
          graceUntil: null,
          note: input.reason,
          version: sql`${schema.entitlements.version} + 1`,
          updatedAt: now,
        },
      });
  } else if (input.action === "grant_days") {
    const days = Math.max(1, Math.min(3650, input.durationDays ?? 30));
    const end = computeStackedPeriodEnd(existing?.currentPeriodEnd ?? null, days, now);
    await db
      .insert(schema.entitlements)
      .values({
        userId: input.userId,
        emailSnapshot: input.email ?? "",
        planCode: "pro",
        status: "active",
        billingInterval: "custom",
        source: "owner_grant",
        currentPeriodStart: existing?.currentPeriodStart ?? now,
        currentPeriodEnd: end,
        note: input.reason,
        version: existing ? existing.version + 1 : 1,
        updatedAt: now,
      })
      .onConflictDoUpdate({
        target: schema.entitlements.userId,
        set: {
          planCode: "pro",
          status: "active",
          source: existing?.source === "owner_permanent" ? "owner_permanent" : "owner_grant",
          currentPeriodEnd: existing?.isPermanent ? null : end,
          graceUntil: null,
          note: input.reason,
          version: sql`${schema.entitlements.version} + 1`,
          updatedAt: now,
        },
      });
  } else if (input.action === "set_founder") {
    await db
      .update(schema.entitlements)
      .set({ isFounder: Boolean(input.isFounder), version: sql`${schema.entitlements.version} + 1`, updatedAt: now })
      .where(eq(schema.entitlements.userId, input.userId));
  }

  await logAdminAction(actorId, `entitlement.${input.action}`, "entitlement", input.userId, {
    durationDays: input.durationDays ?? null,
    reason: input.reason,
  });

  const { entitlement } = await getOrSyncUserEntitlement({
    userId: input.userId,
    email: existing?.emailSnapshot || input.email || "",
  });
  return entitlement;
}

export async function adminGetOverview() {
  const cfg = getRuntimeConfig();
  if (!isDatabaseConfigured()) {
    return {
      configured: false,
      kpis: {
        totalAccounts: 0,
        freeAccounts: 0,
        trialAccounts: 0,
        proAccounts: 0,
        permanentAccounts: 0,
        activeKeys: 0,
        totalKeyRedemptions: 0,
        pendingOrders: 0,
        openTickets: 0,
      },
      ownerPermanentConfiguredCount: cfg.ownerPermanentProEmails.length + cfg.ownerPermanentProUserIds.length,
      entitlements: [],
      promos: [],
      orders: [],
      tickets: [],
      auditLog: [],
      releases: await getPublicReleases(),
      catalog: await getPublicPlans(),
    };
  }

  const db = getDb();
  const [
    entRows,
    keys,
    keyRedemptions,
    promos,
    orders,
    tickets,
    auditLog,
    releases,
    catalog,
    pendingOrdersCount,
    openTicketsCount,
  ] = await Promise.all([
    db.select().from(schema.entitlements).orderBy(desc(schema.entitlements.updatedAt)),
    db.select().from(schema.activationKeys),
    db.select({ count: sql<number>`count(*)::int` }).from(schema.activationKeyRedemptions),
    db.select().from(schema.promoCodes).orderBy(desc(schema.promoCodes.createdAt)),
    db.select().from(schema.orders).orderBy(desc(schema.orders.createdAt)).limit(100),
    db.select().from(schema.supportTickets).orderBy(desc(schema.supportTickets.createdAt)).limit(100),
    db.select().from(schema.adminAuditLog).orderBy(desc(schema.adminAuditLog.createdAt)).limit(100),
    getPublicReleases(),
    getPublicPlans(),
    db
      .select({ count: sql<number>`count(*)::int` })
      .from(schema.orders)
      .where(inArray(schema.orders.status, ["pending", "awaiting_verification"])),
    db.select({ count: sql<number>`count(*)::int` }).from(schema.supportTickets).where(eq(schema.supportTickets.status, "open")),
  ]);
  const ents = entRows.slice(0, 200);

  const now = new Date();
  const nowMs = now.getTime();
  const graceMs = catalog.config.gracePeriodHours * 3_600_000;
  let freeAccounts = 0;
  let trialAccounts = 0;
  let proAccounts = 0;
  let permanentAccounts = 0;
  for (const e of entRows) {
    if (e.isPermanent || isPermanentOwnerAccount(e.userId, e.emailSnapshot, cfg)) {
      permanentAccounts++;
      proAccounts++;
      continue;
    }
    const isProPlan = e.planCode === "pro" && e.status !== "revoked" && e.status !== "expired";
    let activePro = false;
    if (isProPlan && e.currentPeriodEnd) {
      if (e.currentPeriodEnd.getTime() > nowMs) {
        activePro = true;
      } else if (e.status !== "trialing") {
        const graceEnd =
          e.graceUntil && e.graceUntil.getTime() > e.currentPeriodEnd.getTime()
            ? e.graceUntil
            : new Date(e.currentPeriodEnd.getTime() + graceMs);
        activePro = graceEnd.getTime() > nowMs;
      }
    }
    if (activePro) {
      if (e.status === "trialing") trialAccounts++;
      else proAccounts++;
    } else {
      freeAccounts++;
    }
  }
  const activeKeys = keys.filter((k) => computeKeyStatus(k, now) === "active").length;

  return {
    configured: true,
    kpis: {
      totalAccounts: entRows.length,
      freeAccounts,
      trialAccounts,
      proAccounts,
      permanentAccounts,
      activeKeys,
      totalKeyRedemptions: keyRedemptions[0]?.count ?? 0,
      pendingOrders: pendingOrdersCount[0]?.count ?? 0,
      openTickets: openTicketsCount[0]?.count ?? 0,
    },
    ownerPermanentConfiguredCount: cfg.ownerPermanentProEmails.length + cfg.ownerPermanentProUserIds.length,
    entitlements: ents,
    promos,
    orders,
    tickets,
    auditLog,
    releases,
    catalog,
  };
}

export type PlanCode = "free" | "pro";
export type EntitlementStatus = "active" | "trialing" | "grace_period" | "canceled" | "expired" | "revoked";
export type EntitlementSource =
  | "free"
  | "trial"
  | "activation_key"
  | "promo"
  | "owner_grant"
  | "owner_permanent"
  | "gateway";

export interface RawEntitlementRecord {
  userId: string;
  emailSnapshot: string;
  displayNameSnapshot?: string;
  planCode: string;
  status: string;
  billingInterval: string | null;
  currency: string | null;
  source: string;
  sourceRef: string | null;
  isPermanent: boolean;
  isFounder: boolean;
  autoRenew: boolean;
  cancelAtPeriodEnd: boolean;
  currentPeriodStart: Date | null;
  currentPeriodEnd: Date | null;
  graceUntil: Date | null;
  trialUsedAt: Date | null;
  version: number;
  updatedAt: Date;
}

export interface FeatureGrant {
  key: string;
  category: string;
  label: string;
  description: string;
  enabled: boolean;
  limitValue: number | null;
}

export interface ResolvedEntitlement {
  userId: string;
  email: string;
  planCode: PlanCode;
  effectiveTier: PlanCode;
  status: EntitlementStatus;
  billingInterval: string | null;
  currency: string | null;
  source: EntitlementSource;
  isPermanent: boolean;
  isFounder: boolean;
  isProActive: boolean;
  autoRenew: boolean;
  cancelAtPeriodEnd: boolean;
  trialEligible: boolean;
  currentPeriodStart: string | null;
  currentPeriodEnd: string | null;
  graceUntil: string | null;
  daysRemaining: number | null;
  dailyQuota: number;
  monthlyQuota: number;
  maxSchedules: number;
  maxConnectors: number;
  maxDevices: number;
  version: number;
  serverTimeIso: string;
  graceHours: number;
  features: Record<string, { enabled: boolean; limitValue: number | null }>;
}

const DAY_MS = 86_400_000;

/**
 * Computes the new period end when adding a Prepaid Pass or activation key.
 * Always stacks onto the later of `now` or existing active `currentPeriodEnd`,
 * so renewing early never steals paid days from the user.
 */
export function computeStackedPeriodEnd(
  existingEnd: Date | null,
  durationDays: number,
  now = new Date()
): Date {
  const safeDays = Math.max(1, Math.floor(durationDays));
  const baseMs = existingEnd && existingEnd.getTime() > now.getTime() ? existingEnd.getTime() : now.getTime();
  return new Date(baseMs + safeDays * DAY_MS);
}

/** Computes effective status and whether Pro features should currently be unlocked. */
export function resolveEffectiveEntitlement(params: {
  record: RawEntitlementRecord | null;
  userId: string;
  email: string;
  isPermanentOwner: boolean;
  trialEnabled: boolean;
  gracePeriodHours: number;
  freeFeatures: FeatureGrant[];
  proFeatures: FeatureGrant[];
  now?: Date;
}): ResolvedEntitlement {
  const now = params.now ?? new Date();
  const nowMs = now.getTime();
  const rec = params.record;
  const graceHours = Math.max(0, Math.min(720, params.gracePeriodHours));

  let planCode: PlanCode = "free";
  let status: EntitlementStatus = "active";
  let source: EntitlementSource = "free";
  let isPermanent = false;
  let isFounder = rec?.isFounder ?? false;
  let periodStart: Date | null = rec?.currentPeriodStart ?? null;
  let periodEnd: Date | null = rec?.currentPeriodEnd ?? null;
  let graceUntil: Date | null = rec?.graceUntil ?? null;
  let billingInterval: string | null = rec?.billingInterval ?? null;

  if (params.isPermanentOwner) {
    planCode = "pro";
    status = "active";
    source = "owner_permanent";
    isPermanent = true;
    isFounder = true;
    billingInterval = "lifetime";
    periodEnd = null;
    graceUntil = null;
  } else if (rec && rec.planCode === "pro") {
    source = (rec.source as EntitlementSource) || "owner_grant";
    if (rec.status === "revoked" || rec.status === "expired") {
      planCode = "free";
      status = rec.status;
    } else if (rec.isPermanent) {
      planCode = "pro";
      status = "active";
      isPermanent = true;
      billingInterval = "lifetime";
      periodEnd = null;
      graceUntil = null;
    } else if (periodEnd && periodEnd.getTime() > nowMs) {
      planCode = "pro";
      status = rec.status === "trialing" ? "trialing" : rec.cancelAtPeriodEnd ? "canceled" : "active";
    } else if (periodEnd) {
      const effectiveGraceEnd =
        graceUntil && graceUntil.getTime() > periodEnd.getTime()
          ? graceUntil
          : new Date(periodEnd.getTime() + graceHours * 3_600_000);
      if (rec.status !== "trialing" && effectiveGraceEnd.getTime() > nowMs) {
        planCode = "pro";
        status = "grace_period";
        graceUntil = effectiveGraceEnd;
      } else {
        planCode = "free";
        status = "expired";
      }
    } else {
      planCode = "free";
      status = "expired";
    }
  }

  const isProActive = planCode === "pro";
  const featureList = isProActive ? params.proFeatures : params.freeFeatures;
  const featureMap: Record<string, { enabled: boolean; limitValue: number | null }> = {};
  for (const f of featureList) {
    featureMap[f.key] = { enabled: f.enabled, limitValue: f.limitValue };
  }

  const limitOr = (key: string, fallback: number) => featureMap[key]?.limitValue ?? fallback;
  const daysRemaining =
    isProActive && !isPermanent && periodEnd
      ? Math.max(0, Math.ceil((periodEnd.getTime() - nowMs) / DAY_MS))
      : null;

  return {
    userId: params.userId,
    email: params.email || rec?.emailSnapshot || "",
    planCode,
    effectiveTier: planCode,
    status,
    billingInterval,
    currency: rec?.currency ?? null,
    source,
    isPermanent,
    isFounder,
    isProActive,
    autoRenew: rec?.autoRenew ?? false,
    cancelAtPeriodEnd: rec?.cancelAtPeriodEnd ?? false,
    trialEligible: params.trialEnabled && !isProActive && !rec?.trialUsedAt && !params.isPermanentOwner,
    currentPeriodStart: periodStart ? periodStart.toISOString() : null,
    currentPeriodEnd: periodEnd ? periodEnd.toISOString() : null,
    graceUntil: graceUntil ? graceUntil.toISOString() : null,
    daysRemaining,
    dailyQuota: limitOr("quota.daily", isProActive ? 1000 : 100),
    monthlyQuota: limitOr("quota.monthly", isProActive ? 10000 : 500),
    maxSchedules: limitOr("automation.max_rules", isProActive ? 9999 : 3),
    maxConnectors: limitOr("mcp.max_connectors", isProActive ? 9999 : 5),
    maxDevices: limitOr("devices.max_paired", isProActive ? 5 : 1),
    version: Number(rec?.version ?? 1),
    serverTimeIso: now.toISOString(),
    graceHours,
    features: featureMap,
  };
}

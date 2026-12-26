import {
  bigint,
  boolean,
  index,
  integer,
  jsonb,
  pgTable,
  primaryKey,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core";

export const plans = pgTable("plans", {
  id: uuid("id").defaultRandom().primaryKey(),
  code: text("code").notNull().unique(), // 'free' | 'pro'
  name: text("name").notNull(),
  tagline: text("tagline").notNull().default(""),
  description: text("description").notNull().default(""),
  isActive: boolean("is_active").notNull().default(true),
  sortOrder: integer("sort_order").notNull().default(0),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
});

export const planPrices = pgTable(
  "plan_prices",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    planId: uuid("plan_id")
      .notNull()
      .references(() => plans.id, { onDelete: "cascade" }),
    interval: text("interval").notNull(), // 'month' (30d) | 'year' (365d)
    durationDays: integer("duration_days").notNull(), // 30 | 365
    currency: text("currency").notNull(), // 'INR' | 'USD'
    amountMinor: integer("amount_minor").notNull(), // paise / cents
    compareAtMinor: integer("compare_at_minor"),
    gatewayPriceRef: text("gateway_price_ref"),
    isActive: boolean("is_active").notNull().default(true),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("plan_prices_plan_interval_currency_uidx").on(t.planId, t.interval, t.currency)]
);

export const planFeatures = pgTable(
  "plan_features",
  {
    planId: uuid("plan_id")
      .notNull()
      .references(() => plans.id, { onDelete: "cascade" }),
    featureKey: text("feature_key").notNull(),
    category: text("category").notNull().default("Core"),
    displayLabel: text("display_label").notNull(),
    description: text("description").notNull().default(""),
    enabled: boolean("enabled").notNull().default(true),
    limitValue: bigint("limit_value", { mode: "number" }),
    sortOrder: integer("sort_order").notNull().default(0),
  },
  (t) => [primaryKey({ columns: [t.planId, t.featureKey] })]
);

export const appConfig = pgTable("app_config", {
  key: text("key").primaryKey(),
  valueJson: jsonb("value_json").notNull(),
  description: text("description").notNull().default(""),
  updatedBy: text("updated_by"),
  updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
});

export const entitlements = pgTable(
  "entitlements",
  {
    userId: text("user_id").primaryKey(), // Supabase Auth UUID
    emailSnapshot: text("email_snapshot").notNull().default(""),
    displayNameSnapshot: text("display_name_snapshot").notNull().default(""),
    planCode: text("plan_code").notNull().default("free"), // 'free' | 'pro'
    status: text("status").notNull().default("active"), // 'active'|'trialing'|'grace_period'|'canceled'|'expired'|'revoked'
    billingInterval: text("billing_interval"), // 'month'|'year'|'lifetime'|'custom'
    currency: text("currency"),
    source: text("source").notNull().default("free"), // 'free'|'trial'|'activation_key'|'promo'|'owner_grant'|'owner_permanent'|'gateway'
    sourceRef: text("source_ref"), // key_id / order_id / promo_code
    isPermanent: boolean("is_permanent").notNull().default(false),
    isFounder: boolean("is_founder").notNull().default(false),
    autoRenew: boolean("auto_renew").notNull().default(false),
    cancelAtPeriodEnd: boolean("cancel_at_period_end").notNull().default(false),
    priceLockMinor: integer("price_lock_minor"),
    referredBy: text("referred_by"),
    currentPeriodStart: timestamp("current_period_start", { withTimezone: true }),
    currentPeriodEnd: timestamp("current_period_end", { withTimezone: true }),
    graceUntil: timestamp("grace_until", { withTimezone: true }),
    trialUsedAt: timestamp("trial_used_at", { withTimezone: true }),
    note: text("note").notNull().default(""),
    version: bigint("version", { mode: "number" }).notNull().default(1),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    index("entitlements_plan_status_idx").on(t.planCode, t.status),
    index("entitlements_email_idx").on(t.emailSnapshot),
  ]
);

export const entitlementEvents = pgTable(
  "entitlement_events",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    userId: text("user_id").notNull(),
    eventType: text("event_type").notNull(),
    actorType: text("actor_type").notNull(), // 'user'|'owner'|'webhook'|'system'
    actorId: text("actor_id").notNull().default(""),
    previousState: jsonb("previous_state"),
    newState: jsonb("new_state"),
    reason: text("reason").notNull().default(""),
    idempotencyKey: text("idempotency_key").unique(),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index("entitlement_events_user_created_idx").on(t.userId, t.createdAt)]
);

/** Manual Pro Activation Keys created & controlled by the Owner in /admin. */
export const activationKeys = pgTable(
  "activation_keys",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    keyHash: text("key_hash").notNull().unique(), // SHA-256 hex of normalized key
    keyPrefix: text("key_prefix").notNull(), // Masked hint e.g. JRV-PRO-••••-••••-7K9M
    keyPlaintextAdmin: text("key_plaintext_admin"), // Optional encrypted-at-rest or cleared if one-time mode
    batchId: text("batch_id").notNull().default(""),
    label: text("label").notNull().default(""),
    notes: text("notes").notNull().default(""),
    planCode: text("plan_code").notNull().default("pro"),
    isLifetime: boolean("is_lifetime").notNull().default(false),
    durationDays: integer("duration_days"), // NULL when isLifetime=true
    grantsFounderBadge: boolean("grants_founder_badge").notNull().default(false),
    maxRedemptions: integer("max_redemptions").notNull().default(1),
    redeemedCount: integer("redeemed_count").notNull().default(0),
    boundEmail: text("bound_email"), // Optional email lock (lowercased)
    expiresAt: timestamp("expires_at", { withTimezone: true }), // Must redeem before this timestamp
    status: text("status").notNull().default("active"), // 'active'|'paused'|'revoked'
    createdBy: text("created_by").notNull().default("owner"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    index("activation_keys_status_idx").on(t.status),
    index("activation_keys_batch_idx").on(t.batchId),
  ]
);

export const activationKeyRedemptions = pgTable(
  "activation_key_redemptions",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    keyId: uuid("key_id")
      .notNull()
      .references(() => activationKeys.id, { onDelete: "cascade" }),
    userId: text("user_id").notNull(),
    emailSnapshot: text("email_snapshot").notNull().default(""),
    installId: text("install_id").notNull().default(""),
    grantedDays: integer("granted_days"), // NULL = Lifetime
    grantedPermanent: boolean("granted_permanent").notNull().default(false),
    previousPeriodEnd: timestamp("previous_period_end", { withTimezone: true }),
    newPeriodEnd: timestamp("new_period_end", { withTimezone: true }),
    revokedAt: timestamp("revoked_at", { withTimezone: true }),
    redeemedAt: timestamp("redeemed_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    uniqueIndex("activation_key_redemptions_key_user_uidx").on(t.keyId, t.userId),
    index("activation_key_redemptions_user_idx").on(t.userId),
  ]
);

export const promoCodes = pgTable("promo_codes", {
  code: text("code").primaryKey(), // UPPERCASE
  description: text("description").notNull().default(""),
  grantType: text("grant_type").notNull(), // 'percent_off'|'fixed_off'|'free_days'
  discountValue: integer("discount_value").notNull(), // percent (1-100), minor currency units, or days
  currency: text("currency"), // NULL = applies to both INR & USD
  stackableWithYearly: boolean("stackable_with_yearly").notNull().default(false),
  maxRedemptions: integer("max_redemptions"), // NULL = unlimited
  redeemedCount: integer("redeemed_count").notNull().default(0),
  expiresAt: timestamp("expires_at", { withTimezone: true }),
  isActive: boolean("is_active").notNull().default(true),
  createdBy: text("created_by").notNull().default("owner"),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
});

export const promoRedemptions = pgTable(
  "promo_redemptions",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    promoCode: text("promo_code")
      .notNull()
      .references(() => promoCodes.code, { onDelete: "cascade" }),
    userId: text("user_id").notNull(),
    orderId: uuid("order_id"),
    redeemedAt: timestamp("redeemed_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("promo_redemptions_code_user_uidx").on(t.promoCode, t.userId)]
);

export const orders = pgTable(
  "orders",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    userId: text("user_id").notNull(),
    emailSnapshot: text("email_snapshot").notNull().default(""),
    planPriceId: uuid("plan_price_id").references(() => planPrices.id, { onDelete: "set null" }),
    planCode: text("plan_code").notNull().default("pro"),
    interval: text("interval").notNull(), // 'month'|'year'
    durationDays: integer("duration_days").notNull(),
    promoCode: text("promo_code"),
    subtotalMinor: integer("subtotal_minor").notNull(),
    discountMinor: integer("discount_minor").notNull().default(0),
    totalMinor: integer("total_minor").notNull(),
    currency: text("currency").notNull(), // 'INR'|'USD'
    providerCode: text("provider_code").notNull().default("pending_free_gateway"),
    providerOrderId: text("provider_order_id"),
    providerPaymentId: text("provider_payment_id"),
    status: text("status").notNull().default("pending"), // 'pending'|'awaiting_verification'|'paid'|'failed'|'refunded'|'expired'
    acceptedNoRefundPolicy: boolean("accepted_no_refund_policy").notNull().default(false),
    metadata: jsonb("metadata").notNull().default({}),
    paidAt: timestamp("paid_at", { withTimezone: true }),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index("orders_user_created_idx").on(t.userId, t.createdAt)]
);

export const webhookEvents = pgTable(
  "webhook_events",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    providerCode: text("provider_code").notNull(),
    externalEventId: text("external_event_id").notNull(),
    signatureValid: boolean("signature_valid").notNull().default(false),
    payloadJson: jsonb("payload_json").notNull(),
    status: text("status").notNull().default("received"), // 'received'|'processed'|'ignored'|'failed'
    errorMessage: text("error_message"),
    processedAt: timestamp("processed_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("webhook_events_provider_ext_uidx").on(t.providerCode, t.externalEventId)]
);

export const userDevices = pgTable(
  "user_devices",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    userId: text("user_id").notNull(),
    installId: text("install_id").notNull(),
    deviceLabel: text("device_label").notNull().default("Android Device"),
    platform: text("platform").notNull().default("android"), // 'android'|'web'
    appVersion: text("app_version").notNull().default(""),
    lastSeenAt: timestamp("last_seen_at", { withTimezone: true }).notNull().defaultNow(),
    revokedAt: timestamp("revoked_at", { withTimezone: true }),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("user_devices_user_install_uidx").on(t.userId, t.installId)]
);

export const trialClaims = pgTable(
  "trial_claims",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    userId: text("user_id").notNull().unique(),
    emailHashSha256: text("email_hash_sha256").notNull(),
    installIdHashSha256: text("install_id_hash_sha256").notNull().default(""),
    claimedAt: timestamp("claimed_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("trial_claims_email_hash_uidx").on(t.emailHashSha256)]
);

export const invoices = pgTable("invoices", {
  id: uuid("id").defaultRandom().primaryKey(),
  invoiceNumber: text("invoice_number").notNull().unique(),
  orderId: uuid("order_id").references(() => orders.id, { onDelete: "set null" }),
  userId: text("user_id").notNull(),
  buyerName: text("buyer_name").notNull().default(""),
  buyerEmail: text("buyer_email").notNull().default(""),
  countryCode: text("country_code").notNull().default(""),
  taxAmountMinor: integer("tax_amount_minor").notNull().default(0),
  totalMinor: integer("total_minor").notNull(),
  currency: text("currency").notNull(),
  issuedAt: timestamp("issued_at", { withTimezone: true }).notNull().defaultNow(),
});

export const releases = pgTable("releases", {
  id: uuid("id").defaultRandom().primaryKey(),
  versionName: text("version_name").notNull(),
  versionCode: integer("version_code").notNull().unique(),
  channel: text("channel").notNull().default("stable"), // 'stable'|'beta'
  downloadUrl: text("download_url").notNull(),
  sha256: text("sha256").notNull().default(""),
  sizeBytes: bigint("size_bytes", { mode: "number" }).notNull().default(0),
  minAndroidSdk: integer("min_android_sdk").notNull().default(26),
  changelogMd: text("changelog_md").notNull().default(""),
  isLatest: boolean("is_latest").notNull().default(false),
  publishedAt: timestamp("published_at", { withTimezone: true }).notNull().defaultNow(),
});

export const supportTickets = pgTable(
  "support_tickets",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    userId: text("user_id"),
    email: text("email").notNull().default(""),
    orderId: text("order_id"),
    category: text("category").notNull().default("billing"), // 'billing'|'key_activation'|'bug'|'refund'|'other'
    message: text("message").notNull(),
    appVersion: text("app_version").notNull().default(""),
    status: text("status").notNull().default("open"), // 'open'|'in_progress'|'resolved'|'closed'
    adminNote: text("admin_note").notNull().default(""),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index("support_tickets_status_idx").on(t.status)]
);

export const emailLog = pgTable("email_log", {
  id: uuid("id").defaultRandom().primaryKey(),
  userId: text("user_id"),
  recipientEmail: text("recipient_email").notNull(),
  templateKey: text("template_key").notNull(),
  dedupeKey: text("dedupe_key").notNull().unique(),
  status: text("status").notNull().default("sent"),
  sentAt: timestamp("sent_at", { withTimezone: true }).notNull().defaultNow(),
});

export const adminSessions = pgTable("admin_sessions", {
  id: uuid("id").defaultRandom().primaryKey(),
  tokenHash: text("token_hash").notNull().unique(),
  ownerUserId: text("owner_user_id").notNull(),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
  revokedAt: timestamp("revoked_at", { withTimezone: true }),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
});

export const adminLockouts = pgTable("admin_lockouts", {
  lockKey: text("lock_key").primaryKey(),
  failures: integer("failures").notNull().default(0),
  lockedUntil: timestamp("locked_until", { withTimezone: true }),
  updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
});

export const adminAuditLog = pgTable(
  "admin_audit_log",
  {
    id: uuid("id").defaultRandom().primaryKey(),
    actorId: text("actor_id").notNull(),
    action: text("action").notNull(),
    targetType: text("target_type").notNull(),
    targetId: text("target_id").notNull().default(""),
    details: jsonb("details").notNull().default({}),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index("admin_audit_log_created_idx").on(t.createdAt)]
);

import { z } from "zod";

export const createKeysSchema = z.object({
  count: z.number().int().min(1).max(100).default(1),
  label: z.string().trim().max(120).default(""),
  notes: z.string().trim().max(500).default(""),
  batchId: z.string().trim().max(64).default(""),
  isLifetime: z.boolean().default(false),
  durationDays: z.number().int().min(1).max(3650).nullable().optional(),
  grantsFounderBadge: z.boolean().default(false),
  maxRedemptions: z.number().int().min(1).max(10000).default(1),
  boundEmail: z.string().trim().email().max(200).optional().or(z.literal("")),
  expiresAt: z.string().datetime().optional().or(z.literal("")),
});

export const updateKeySchema = z.object({
  action: z.enum(["pause", "resume", "revoke", "update"]),
  cascadeRevokeUsers: z.boolean().optional(),
  label: z.string().trim().max(120).optional(),
  notes: z.string().trim().max(500).optional(),
  maxRedemptions: z.number().int().min(1).max(10000).optional(),
  expiresAt: z.string().datetime().nullable().optional(),
  durationDays: z.number().int().min(1).max(3650).nullable().optional(),
});

export const redeemKeySchema = z.object({
  key: z.string().trim().min(10).max(64),
  installId: z.string().trim().max(128).optional().default(""),
});

export const createPromoSchema = z
  .object({
    code: z
      .string()
      .trim()
      .toUpperCase()
      .regex(/^[A-Z0-9_-]{3,32}$/),
    description: z.string().trim().max(240).default(""),
    grantType: z.enum(["percent_off", "fixed_off", "free_days"]),
    discountValue: z.number().int().min(1).max(10_000_000),
    currency: z.enum(["INR", "USD"]).nullable().optional(),
    stackableWithYearly: z.boolean().default(false),
    maxRedemptions: z.number().int().min(1).max(1_000_000).nullable().optional(),
    expiresAt: z.string().datetime().nullable().optional(),
    isActive: z.boolean().default(true),
  })
  .superRefine((data, ctx) => {
    if (data.grantType === "free_days" && data.discountValue > 3650) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ["discountValue"],
        message: "Free Pro days must be between 1 and 3650.",
      });
    }
    if (data.grantType === "percent_off" && data.discountValue > 100) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ["discountValue"],
        message: "Percent off must be between 1 and 100.",
      });
    }
  });

export const previewPromoSchema = z.object({
  code: z.string().trim().min(2).max(32),
  interval: z.enum(["month", "year"]),
  currency: z.enum(["INR", "USD"]),
});

export const checkoutCreateSchema = z.object({
  interval: z.enum(["month", "year"]),
  currency: z.enum(["INR", "USD"]),
  promoCode: z.string().trim().max(32).optional().or(z.literal("")),
  acceptedNoRefundPolicy: z.literal(true, {
    errorMap: () => ({ message: "Please confirm the no-refund policy before continuing." }),
  }),
});

export const entitlementMutationSchema = z
  .object({
    action: z.enum(["grant_days", "grant_permanent", "revoke", "set_founder"]),
    userId: z.string().trim().min(4).max(128),
    email: z.string().trim().email().max(200).optional().or(z.literal("")),
    durationDays: z.number().int().min(1).max(3650).optional(),
    isFounder: z.boolean().optional(),
    reason: z.string().trim().max(240).default("Owner dashboard action"),
  })
  .superRefine((data, ctx) => {
    if (data.action === "set_founder" && typeof data.isFounder !== "boolean") {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ["isFounder"],
        message: "isFounder is required for set_founder.",
      });
    }
  });

export const configUpdateSchema = z
  .object({
    key: z.enum([
      "trial_enabled",
      "trial_days",
      "grace_period_hours",
      "checkout_enabled",
      "free_gateway_mode",
      "announcement_banner",
      "no_refund_policy_text",
    ]),
    value: z.unknown(),
  })
  .superRefine((data, ctx) => {
    const fail = (message: string) =>
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["value"], message });
    const v = data.value;
    switch (data.key) {
      case "trial_enabled":
      case "checkout_enabled":
        if (typeof v !== "boolean") fail(`${data.key} must be true or false.`);
        break;
      case "trial_days":
        if (typeof v !== "number" || !Number.isInteger(v) || v < 1 || v > 30) {
          fail("trial_days must be a whole number from 1 to 30.");
        }
        break;
      case "grace_period_hours":
        if (typeof v !== "number" || !Number.isInteger(v) || v < 0 || v > 720) {
          fail("grace_period_hours must be a whole number from 0 to 720.");
        }
        break;
      case "free_gateway_mode":
        if (typeof v !== "string" || !/^[a-z0-9_]{1,64}$/.test(v.trim())) {
          fail("free_gateway_mode must be a short adapter name.");
        }
        break;
      case "announcement_banner":
        if (typeof v !== "string" || v.length > 300) {
          fail("announcement_banner must be text up to 300 characters.");
        }
        break;
      case "no_refund_policy_text":
        if (typeof v !== "string" || v.length < 1 || v.length > 1000) {
          fail("no_refund_policy_text must be text from 1 to 1000 characters.");
        }
        break;
    }
  });

export const createReleaseSchema = z.object({
  versionName: z.string().trim().min(1).max(40),
  versionCode: z.number().int().min(1).max(1_000_000),
  channel: z.enum(["stable", "beta"]).default("stable"),
  downloadUrl: z.string().trim().url().max(500),
  sha256: z.string().trim().max(64).default(""),
  sizeBytes: z.number().int().min(0).default(0),
  minAndroidSdk: z.number().int().min(21).max(36).default(26),
  changelogMd: z.string().trim().max(8000).default(""),
  isLatest: z.boolean().default(true),
});

export const createTicketSchema = z.object({
  email: z.string().trim().email().max(200).optional().or(z.literal("")),
  orderId: z.string().trim().max(128).optional().or(z.literal("")),
  category: z.enum(["billing", "key_activation", "bug", "refund", "other"]).default("billing"),
  message: z.string().trim().min(10).max(2000),
  appVersion: z.string().trim().max(40).default(""),
});

export const deviceRegisterSchema = z.object({
  installId: z.string().trim().min(8).max(128),
  deviceLabel: z.string().trim().max(120).default("Android Device"),
  platform: z.enum(["android", "web"]).default("android"),
  appVersion: z.string().trim().max(40).default(""),
});

import test from "node:test";
import assert from "node:assert/strict";
import {
  canonicalEmailHash,
  decryptSecretField,
  encryptSecretField,
  generateActivationKey,
  hashActivationKey,
  maskActivationKey,
  normalizeActivationKey,
  signBridgePayload,
  verifyBridgeSignature,
} from "../src/lib/crypto";
import { isPermanentOwnerAccount } from "../src/lib/config";
import { computeStackedPeriodEnd, resolveEffectiveEntitlement } from "../src/lib/entitlements";
import { computeKeyStatus, csvEscape, generateKeyBatch } from "../src/lib/keys";
import { applyPromoDiscount, computeSavingsPercent, detectCurrencyFromCountry, formatPriceMinor } from "../src/lib/pricing";

test("activation key generation, normalization, masking, and hashing", () => {
  const key = generateActivationKey();
  assert.match(key, /^JRV-PRO-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$/);
  assert.equal(normalizeActivationKey(`  ${key.toLowerCase().replaceAll("-", " ")}  `), key);
  assert.equal(normalizeActivationKey(key.replace("JRV-PRO-", "")), key);
  assert.equal(normalizeActivationKey("INVALID-KEY"), null);
  assert.ok(maskActivationKey(key).endsWith(key.slice(-4)));
  assert.ok(!maskActivationKey(key).includes(key.slice(8, 12)));
  assert.equal(hashActivationKey(key).length, 64);

  const batch = generateKeyBatch(25);
  assert.equal(batch.length, 25);
  assert.equal(new Set(batch.map((b) => b.plaintext)).size, 25);
});

test("CSV escaping neutralizes spreadsheet formula injection", () => {
  assert.equal(csvEscape("=CMD|' /C calc'!A0"), `"'=CMD|' /C calc'!A0"`);
  assert.equal(csvEscape("normal label"), `"normal label"`);
});

test("key status transitions accurately", () => {
  const now = new Date("2026-12-26T12:00:00Z");
  assert.equal(computeKeyStatus({ status: "active", redeemedCount: 0, maxRedemptions: 1, expiresAt: null }, now), "active");
  assert.equal(computeKeyStatus({ status: "paused", redeemedCount: 0, maxRedemptions: 1, expiresAt: null }, now), "paused");
  assert.equal(computeKeyStatus({ status: "revoked", redeemedCount: 0, maxRedemptions: 1, expiresAt: null }, now), "revoked");
  assert.equal(computeKeyStatus({ status: "active", redeemedCount: 3, maxRedemptions: 3, expiresAt: null }, now), "exhausted");
  assert.equal(
    computeKeyStatus({ status: "active", redeemedCount: 0, maxRedemptions: 5, expiresAt: "2026-12-25T00:00:00Z" }, now),
    "expired"
  );
});

test("permanent owner allowlist detects both configured owner accounts", () => {
  const cfg = {
    ownerPermanentProEmails: ["founder1@example.com", "founder2@example.com"],
    ownerPermanentProUserIds: ["aaaaaaaa-1111-4111-8111-111111111111"],
  };
  assert.equal(isPermanentOwnerAccount("x", "FOUNDER1@example.com", cfg), true);
  assert.equal(isPermanentOwnerAccount("y", "founder2@example.com", cfg), true);
  assert.equal(isPermanentOwnerAccount("aaaaaaaa-1111-4111-8111-111111111111", "other@example.com", cfg), true);
  assert.equal(isPermanentOwnerAccount("z", "regular@example.com", cfg), false);
});

test("entitlement resolver protects basic free features, stacks prepaid days, and honors permanent owner Pro", () => {
  const now = new Date("2026-12-26T12:00:00Z");
  const freeF = [{ key: "voice.core", category: "Core", label: "Voice", description: "", enabled: true, limitValue: null }];
  const proF = [
    ...freeF,
    { key: "quota.daily", category: "AI", label: "Quota", description: "", enabled: true, limitValue: 1000 },
  ];

  // Free user always keeps basic voice
  const freeEnt = resolveEffectiveEntitlement({
    record: null,
    userId: "u1",
    email: "u1@example.com",
    isPermanentOwner: false,
    trialEnabled: true,
    gracePeriodHours: 72,
    freeFeatures: freeF,
    proFeatures: proF,
    now,
  });
  assert.equal(freeEnt.isProActive, false);
  assert.equal(freeEnt.features["voice.core"]?.enabled, true);
  assert.equal(freeEnt.trialEligible, true);

  // Permanent owner account never expires
  const ownerEnt = resolveEffectiveEntitlement({
    record: null,
    userId: "owner1",
    email: "founder1@example.com",
    isPermanentOwner: true,
    trialEnabled: true,
    gracePeriodHours: 72,
    freeFeatures: freeF,
    proFeatures: proF,
    now,
  });
  assert.equal(ownerEnt.isProActive, true);
  assert.equal(ownerEnt.isPermanent, true);
  assert.equal(ownerEnt.source, "owner_permanent");
  assert.equal(ownerEnt.currentPeriodEnd, null);

  // Prepaid pass stacks onto existing future expiry
  const existingEnd = new Date("2027-01-10T12:00:00Z");
  const stacked = computeStackedPeriodEnd(existingEnd, 30, now);
  assert.equal(stacked.toISOString(), "2027-02-09T12:00:00.000Z");

  // Grace period keeps paying user active for 72h after period end
  const justExpired = new Date(now.getTime() - 24 * 3_600_000);
  const graceEnt = resolveEffectiveEntitlement({
    record: {
      userId: "u2",
      emailSnapshot: "u2@example.com",
      planCode: "pro",
      status: "active",
      billingInterval: "month",
      currency: "INR",
      source: "gateway",
      sourceRef: null,
      isPermanent: false,
      isFounder: false,
      autoRenew: false,
      cancelAtPeriodEnd: false,
      currentPeriodStart: null,
      currentPeriodEnd: justExpired,
      graceUntil: null,
      trialUsedAt: null,
      version: 2,
      updatedAt: now,
    },
    userId: "u2",
    email: "u2@example.com",
    isPermanentOwner: false,
    trialEnabled: true,
    gracePeriodHours: 72,
    freeFeatures: freeF,
    proFeatures: proF,
    now,
  });
  assert.equal(graceEnt.isProActive, true);
  assert.equal(graceEnt.status, "grace_period");
});

test("bridge HMAC verification rejects tampering and stale timestamps", () => {
  const secret = "test-bridge-secret-32-chars-minimum";
  const body = JSON.stringify({ action: "status", userId: "abc" });
  const ts = String(Math.floor(Date.now() / 1000));
  const sig = signBridgePayload(secret, ts, body);
  assert.equal(verifyBridgeSignature(secret, ts, sig, body), true);
  assert.equal(verifyBridgeSignature(secret, ts, sig, body + " "), false);
  assert.equal(verifyBridgeSignature(secret, String(Number(ts) - 600), sig, body), false);
});

test("AES-256-GCM admin key encryption round-trips cleanly", () => {
  const secret = "super-secret-signing-key-value-1234";
  const key = generateActivationKey();
  const enc = encryptSecretField(key, secret);
  assert.ok(enc && !enc.includes(key));
  assert.equal(decryptSecretField(enc, secret), key);
  assert.equal(decryptSecretField(enc, "wrong-secret-value-123456"), null);
});

test("canonical email hash folds Gmail dots and +tags", () => {
  assert.equal(canonicalEmailHash("Jane.Doe+trial1@gmail.com"), canonicalEmailHash("janedoe@googlemail.com"));
  assert.notEqual(canonicalEmailHash("jane@gmail.com"), canonicalEmailHash("john@gmail.com"));
});

test("pricing formatter, savings, region currency, and promo math", () => {
  assert.equal(detectCurrencyFromCountry("IN"), "INR");
  assert.equal(detectCurrencyFromCountry("US"), "USD");
  assert.equal(formatPriceMinor(19900, "INR"), "₹199");
  assert.equal(formatPriceMinor(499, "USD"), "$4.99");
  assert.equal(computeSavingsPercent(19900, 149900), 37);

  const pct = applyPromoDiscount({
    subtotalMinor: 19900,
    interval: "month",
    currency: "INR",
    grantType: "percent_off",
    discountValue: 50,
    promoCurrency: null,
    stackableWithYearly: false,
  });
  assert.equal(pct.allowed, true);
  assert.equal(pct.discountMinor, 9950);
  assert.equal(pct.totalMinor, 9950);

  const blocked = applyPromoDiscount({
    subtotalMinor: 149900,
    interval: "year",
    currency: "INR",
    grantType: "percent_off",
    discountValue: 20,
    promoCurrency: null,
    stackableWithYearly: false,
  });
  assert.equal(blocked.allowed, false);
});

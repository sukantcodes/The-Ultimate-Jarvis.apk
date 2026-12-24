import { test } from "node:test";
import assert from "node:assert/strict";
import {
  buildUsageSnapshot,
  extractBearerToken,
  parseUsageAction,
  sanitizeTokenCount,
  UsageError,
  validateRequestId,
  type UsageRow,
} from "./logic.ts";

test("parseUsageAction accepts status and ignores any client-supplied user_id or counters", () => {
  const parsed = parseUsageAction({ action: "status", user_id: "spoofed", requests_used: 0 });
  assert.deepEqual(parsed, { action: "status" });
});

test("parseUsageAction validates reserve and record requests", () => {
  const r = parseUsageAction({
    action: "reserve",
    request_id: "msg_abc12345",
    source: "agents",
    model_id: "openai/gpt-4o",
    tokens_input: 120.9,
    tokens_output: -5,
  });
  assert.equal(r.action, "reserve");
  assert.equal(r.request_id, "msg_abc12345");
  assert.equal(r.source, "agents");
  assert.equal(r.model_id, "openai/gpt-4o");
  assert.equal(r.tokens_input, 120);
  assert.equal(r.tokens_output, 0);
});

test("validateRequestId rejects short or unsafe identifiers", () => {
  assert.throws(() => validateRequestId("a"), UsageError);
  assert.throws(() => validateRequestId("bad id with spaces"), UsageError);
  assert.throws(() => validateRequestId("drop;table"), UsageError);
  assert.equal(validateRequestId("ses_01:msg_99"), "ses_01:msg_99");
});

test("sanitizeTokenCount clamps negative, NaN, and oversized values", () => {
  assert.equal(sanitizeTokenCount(-10), 0);
  assert.equal(sanitizeTokenCount("oops"), 0);
  assert.equal(sanitizeTokenCount(999_999_999), 10_000_000);
});

test("buildUsageSnapshot starts new user at zero and computes independent remaining quotas", () => {
  const future = new Date(Date.now() + 86_400_000).toISOString();
  const newUserRow: UsageRow = {
    user_id: "user-new",
    requests_used: 0,
    daily_requests_used: 0,
    tokens_input: 0,
    tokens_output: 0,
    daily_limit: 100,
    monthly_limit: 500,
    daily_reset_at: future,
    monthly_reset_at: future,
  };
  const snap = buildUsageSnapshot(newUserRow);
  assert.equal(snap.requests_used, 0);
  assert.equal(snap.daily_requests_used, 0);
  assert.equal(snap.remaining_daily, 100);
  assert.equal(snap.remaining_monthly, 500);
});

test("buildUsageSnapshot resets expired daily window without affecting existing monthly usage", () => {
  const past = new Date(Date.now() - 10_000).toISOString();
  const future = new Date(Date.now() + 86_400_000).toISOString();
  const row: UsageRow = {
    user_id: "user-existing",
    requests_used: 42,
    daily_requests_used: 99,
    tokens_input: 5000,
    tokens_output: 2000,
    daily_limit: 100,
    monthly_limit: 500,
    daily_reset_at: past,
    monthly_reset_at: future,
  };
  const snap = buildUsageSnapshot(row);
  assert.equal(snap.daily_requests_used, 0);
  assert.equal(snap.remaining_daily, 100);
  assert.equal(snap.requests_used, 42);
  assert.equal(snap.remaining_monthly, 458);
});

test("extractBearerToken rejects missing or malformed authorization headers", () => {
  assert.equal(extractBearerToken(null), null);
  assert.equal(extractBearerToken("Basic abcdef"), null);
  assert.equal(extractBearerToken("Bearer short"), null);
  assert.equal(extractBearerToken("Bearer valid_jwt_token_123456"), "valid_jwt_token_123456");
});

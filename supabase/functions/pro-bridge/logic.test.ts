import test from "node:test";
import assert from "node:assert/strict";
import { buildBridgePayload, extractBearer, isPermanentOwner } from "./logic.ts";

test("extractBearer extracts valid token only", () => {
  assert.equal(extractBearer("Bearer abcdef1234567890"), "abcdef1234567890");
  assert.equal(extractBearer("Basic abc"), null);
  assert.equal(extractBearer("Bearer short"), null);
});

test("buildBridgePayload rejects invalid actions and prevents spoofing userId or planCode", () => {
  const authed = { id: "real-uuid", email: "user@example.com", displayName: "User", emailVerified: true };
  assert.equal(buildBridgePayload({ action: "owner_mutate_entitlement" }, authed).ok, false);
  const res = buildBridgePayload(
    {
      action: "redeem_key",
      userId: "spoofed-id",
      planCode: "pro",
      isPermanent: true,
      key: "  jrv-pro-2345-6789-abcd  ",
    },
    authed
  );
  assert.equal(res.ok, true);
  if (res.ok) {
    assert.equal(res.payload.userId, "real-uuid");
    assert.equal(res.payload.planCode, undefined);
    assert.equal(res.payload.isPermanent, undefined);
    assert.equal(res.payload.key, "jrv-pro-2345-6789-abcd");
  }
});

test("isPermanentOwner recognizes both configured owner emails", () => {
  assert.equal(isPermanentOwner("u1", "Me1@gmail.com", "me1@gmail.com,me2@gmail.com", ""), true);
  assert.equal(isPermanentOwner("u2", "me2@gmail.com", "me1@gmail.com,me2@gmail.com", ""), true);
  assert.equal(isPermanentOwner("u3", "guest@gmail.com", "me1@gmail.com,me2@gmail.com", ""), false);
});

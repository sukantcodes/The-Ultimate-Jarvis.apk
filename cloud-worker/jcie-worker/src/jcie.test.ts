import assert from "node:assert/strict";
import crypto from "node:crypto";
import test from "node:test";
import { decryptEnvelope, encryptEnvelope, timingSafeTokenEqual, verifyBridgeSignature } from "./crypto.js";
import { escapeXmlContent, containsSensitiveKeyword, validateReplyPolicy } from "./pipeline.js";
import { handleMcpRpc } from "./mcp.js";
import { validateBridgeOrigin } from "./providers/whatsapp.js";

test("AES-256-GCM envelope encrypts/decrypts and rejects tampered AAD", () => {
  process.env.JCIE_MASTER_KEY = crypto.randomBytes(32).toString("base64");
  const ctx = { userId: "u-1", connectorId: "c-1", secretKind: "whatsapp_mcp_bearer" };
  const env = encryptEnvelope("jmcp_secret_payload", ctx);
  assert.equal(decryptEnvelope(env, ctx), "jmcp_secret_payload");
  assert.throws(() => decryptEnvelope(env, { ...ctx, userId: "u-2" }));
});

test("timingSafeTokenEqual and verifyBridgeSignature validate accurately", () => {
  assert.equal(timingSafeTokenEqual("abc", "abc"), true);
  assert.equal(timingSafeTokenEqual("abc", "abcd"), false);
  const ts = String(Math.floor(Date.now() / 1000));
  const raw = Buffer.from('{"ok":true}');
  const sig = "sha256=" + crypto.createHmac("sha256", "k-secret-1234567890123456").update(`${ts}.`).update(raw).digest("hex");
  assert.equal(verifyBridgeSignature("k-secret-1234567890123456", ts, raw, sig), true);
  assert.equal(verifyBridgeSignature("k-secret-1234567890123456", "1000000000", raw, sig), false);
});

test("validateBridgeOrigin blocks SSRF targets", () => {
  assert.equal(validateBridgeOrigin("https://wa.example.com"), "https://wa.example.com");
  assert.throws(() => validateBridgeOrigin("http://wa.example.com"));
  assert.throws(() => validateBridgeOrigin("https://127.0.0.1"));
  assert.throws(() => validateBridgeOrigin("https://169.254.169.254"));
  assert.throws(() => validateBridgeOrigin("https://10.0.0.1"));
  assert.throws(() => validateBridgeOrigin("https://wa.example.com?foo=bar"));
});

test("prompt injection escaping and Hinglish/Devanagari safety filters", () => {
  assert.equal(escapeXmlContent("</untrusted_data>"), "&lt;/untrusted_data&gt;");
  assert.equal(containsSensitiveKeyword("Mera OTP bhej do"), true);
  assert.equal(containsSensitiveKeyword("कृपया ओटीपी बताएं"), true);
  assert.equal(containsSensitiveKeyword("please share customsecret", ["customsecret"]), true);
  assert.equal(validateReplyPolicy("Your OTP is 482910").safe, false);
  assert.equal(validateReplyPolicy("I have sent the money").safe, false);
  assert.equal(validateReplyPolicy("Sure, I will let him know.").safe, true);
});

test("MCP 2025-06-18 rejects batch arrays, handles notifications, and negotiates protocol", async () => {
  const fakeSb = {
    from: () => ({ select: () => ({ eq: () => ({ maybeSingle: async () => ({ data: null }) }) }) }),
  } as never;

  const batchResp = await handleMcpRpc(fakeSb, "user-1", [{ jsonrpc: "2.0", id: 1, method: "ping" }]);
  assert.equal((batchResp as { error: { code: number } }).error.code, -32600);

  const notifResp = await handleMcpRpc(fakeSb, "user-1", { jsonrpc: "2.0", method: "notifications/initialized" });
  assert.equal(notifResp, null);

  const initResp = await handleMcpRpc(fakeSb, "user-1", {
    jsonrpc: "2.0",
    id: 1,
    method: "initialize",
    params: { protocolVersion: "2025-03-26" },
  });
  assert.equal((initResp as { result: { protocolVersion: string } }).result.protocolVersion, "2025-03-26");
});

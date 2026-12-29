import crypto from "node:crypto";
import http from "node:http";
import { createClient } from "@supabase/supabase-js";
import { sha256Hex, verifyBridgeSignature } from "./crypto.js";
import { DEFAULT_PROTOCOL, handleMcpRpc, SUPPORTED_PROTOCOLS } from "./mcp.js";
import { PermanentPipelineError, processEvent, type QueuedEvent } from "./pipeline.js";

const PORT = Number(process.env.PORT ?? "8080") || 8080;
const WORKER_ID = process.env.WORKER_ID?.trim() || `jcie-worker-${process.pid}`;
const WORKER_VERSION = process.env.WORKER_VERSION?.trim() || "2.0.0";
const POLL_INTERVAL_MS = Math.max(500, Number(process.env.POLL_INTERVAL_MS ?? "2500") || 2500);
const HEARTBEAT_INTERVAL_MS = Math.max(5000, Number(process.env.HEARTBEAT_INTERVAL_MS ?? "30000") || 30_000);
const MAX_BATCH_SIZE = Math.max(1, Math.min(Number(process.env.MAX_BATCH_SIZE ?? "10") || 10, 50));

const SUPABASE_URL = process.env.SUPABASE_URL?.trim();
const SUPABASE_SERVICE_ROLE_KEY = process.env.SUPABASE_SERVICE_ROLE_KEY?.trim();
const BRIDGE_HMAC_SECRET = process.env.JCIE_BRIDGE_HMAC_SECRET?.trim() || "";
const ALLOWED_ORIGINS = new Set(
  (process.env.MCP_ALLOWED_ORIGINS ?? "").split(",").map((s) => s.trim()).filter(Boolean),
);

if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) {
  console.error("[jcie-worker] Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY");
  process.exit(1);
}

const supabase = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
  auth: { persistSession: false, autoRefreshToken: false },
});

let shuttingDown = false;
let inflightLoop: Promise<void> | null = null;
let activeCount = 0;
let lastEventAt: string | null = null;
let lastQueueLagMs = 0;
const sessions = new Map<string, string>(); // sessionId -> userId

async function authenticateMcpUser(authHeader: string): Promise<string | null> {
  const match = /^Bearer\s+(.+)$/i.exec(authHeader.trim());
  if (!match) return null;
  const token = match[1].trim();
  if (!token.startsWith("jmcp_") || token.length < 32) return null;

  const tokenHash = sha256Hex(token);
  const { data, error } = await supabase
    .from("jcie_mcp_tokens")
    .select("id, user_id, expires_at, revoked_at")
    .eq("token_hash", tokenHash)
    .maybeSingle();

  if (error || !data || data.revoked_at) return null;
  if (new Date(data.expires_at).getTime() <= Date.now()) return null;

  void supabase
    .from("jcie_mcp_tokens")
    .update({ last_used_at: new Date().toISOString() })
    .eq("id", data.id);

  return data.user_id as string;
}

async function sendHeartbeat() {
  try {
    const { error } = await supabase.from("jcie_worker_heartbeats").upsert({
      worker_id: WORKER_ID,
      role: "communication_worker",
      status: shuttingDown ? "paused" : "healthy",
      version: WORKER_VERSION,
      active_sessions: activeCount,
      queue_lag_ms: lastQueueLagMs,
      last_event_at: lastEventAt,
      last_heartbeat_at: new Date().toISOString(),
    });
    if (error) console.error("[jcie-worker] heartbeat db error");
  } catch {
    console.error("[jcie-worker] heartbeat failed");
  }
}

async function processOne(ev: QueuedEvent) {
  activeCount++;
  const startedMs = Date.now();
  try {
    await processEvent(supabase, ev, WORKER_ID);
    lastEventAt = new Date().toISOString();
    lastQueueLagMs = Date.now() - startedMs;
  } catch (err) {
    const msg = err instanceof Error ? err.message : "processing_error";
    const permanent = err instanceof PermanentPipelineError;
    await supabase.rpc("jcie_fail_event", {
      p_event_id: ev.id,
      p_worker_id: WORKER_ID,
      p_error: msg,
      p_permanent: permanent,
    });
  } finally {
    activeCount--;
  }
}

async function pollOnce() {
  const { data: claimed, error } = await supabase.rpc("jcie_claim_events", {
    p_worker_id: WORKER_ID,
    p_limit: MAX_BATCH_SIZE,
    p_stale_lock_seconds: 300,
  });
  if (error || !Array.isArray(claimed) || claimed.length === 0) return;

  // Bounded parallel processing so one slow contact does not stall the entire queue.
  await Promise.allSettled((claimed as QueuedEvent[]).map((ev) => processOne(ev)));
}

async function workerLoop() {
  while (!shuttingDown) {
    try {
      await pollOnce();
    } catch {
      console.error("[jcie-worker] poll error");
    }
    if (!shuttingDown) {
      await new Promise((r) => setTimeout(r, POLL_INTERVAL_MS));
    }
  }
}

async function readBoundedBody(req: http.IncomingMessage, maxBytes: number): Promise<Buffer> {
  const chunks: Buffer[] = [];
  let total = 0;
  for await (const chunk of req) {
    const b = Buffer.from(chunk);
    total += b.length;
    if (total > maxBytes) throw new Error("payload_too_large");
    chunks.push(b);
  }
  return Buffer.concat(chunks);
}

const server = http.createServer(async (req, res) => {
  const path = (req.url ?? "/").split("?")[0];

  if (req.method === "GET" && path === "/health") {
    res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" });
    res.end(
      JSON.stringify({
        ok: true,
        worker_id: WORKER_ID,
        version: WORKER_VERSION,
        active_events: activeCount,
        last_event_at: lastEventAt,
        bridge_ingest_enabled: BRIDGE_HMAC_SECRET.length >= 24,
      }),
    );
    return;
  }

  // Internal HMAC-signed incoming event webhook from the co-located edouard-claude/whatsapp-mcp bridge.
  if (req.method === "POST" && path === "/internal/whatsapp-event") {
    if (BRIDGE_HMAC_SECRET.length < 24) {
      res.writeHead(503, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: false, error: "ingest_secret_not_configured" }));
      return;
    }
    let raw: Buffer;
    try {
      raw = await readBoundedBody(req, 128_000);
    } catch {
      res.writeHead(413, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: false, error: "payload_too_large" }));
      return;
    }
    const ts = String(req.headers["x-jcie-timestamp"] ?? "");
    const sig = String(req.headers["x-jcie-signature"] ?? "");
    if (!verifyBridgeSignature(BRIDGE_HMAC_SECRET, ts, raw, sig)) {
      res.writeHead(401, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: false, error: "invalid_signature" }));
      return;
    }

    try {
      const evt = JSON.parse(raw.toString("utf8")) as Record<string, unknown>;
      const userId = String(evt.user_id ?? "").trim();
      const externalId = String(evt.external_event_id ?? "").trim();
      const conversationId = String(evt.conversation_id ?? "").trim();
      const rawContact = String(evt.contact_id ?? "").trim();
      const contactId = rawContact.split("@")[0].replace(/[^\d]/g, "") || rawContact.slice(0, 80);
      if (!userId || !externalId || !contactId) {
        res.writeHead(400, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ ok: false, error: "missing_fields" }));
        return;
      }

      const { data: conn } = await supabase
        .from("jcie_connectors")
        .select("id")
        .eq("user_id", userId)
        .eq("provider_type", "whatsapp_mcp_bridge")
        .neq("status", "revoked")
        .maybeSingle();
      if (!conn?.id) {
        res.writeHead(404, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ ok: false, error: "connector_not_found" }));
        return;
      }

      const { data: enq, error: enqErr } = await supabase.rpc("jcie_enqueue_event", {
        p_user_id: userId,
        p_connector_id: conn.id,
        p_channel: "whatsapp",
        p_direction: evt.sender_is_self === true ? "outbound" : "inbound",
        p_external_event_id: externalId,
        p_conversation_id: conversationId,
        p_contact_id: contactId,
        p_event_type: String(evt.message_type ?? "text").slice(0, 32),
        p_sender_is_self: evt.sender_is_self === true,
        p_payload_metadata: {
          message_type: String(evt.message_type ?? "text").slice(0, 32),
          timestamp: String(evt.timestamp ?? ""),
          provider: "whatsapp_mcp_bridge",
        },
        p_transient_payload: {
          contact_label: String(evt.contact_label ?? "").slice(0, 80),
          text_untrusted: String(evt.text_untrusted ?? "").slice(0, 2000),
        },
        p_delay_ms: 0,
      });

      if (enqErr) {
        res.writeHead(500, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ ok: false, error: "enqueue_failed" }));
        return;
      }

      res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
      res.end(JSON.stringify({ ok: true, result: enq }));
    } catch {
      res.writeHead(400, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: false, error: "invalid_json" }));
    }
    return;
  }

  // Streamable HTTP MCP 2025-06-18 endpoint.
  if (path === "/mcp") {
    const origin = req.headers.origin;
    if (origin && ALLOWED_ORIGINS.size > 0 && !ALLOWED_ORIGINS.has(origin)) {
      res.writeHead(403, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "origin_not_allowed" }));
      return;
    }

    if (req.method === "GET" || req.method === "DELETE") {
      if (req.method === "DELETE") {
        const sid = String(req.headers["mcp-session-id"] ?? "");
        if (sid) sessions.delete(sid);
        res.writeHead(204);
        res.end();
        return;
      }
      res.writeHead(405, { "Content-Type": "application/json", Allow: "POST, DELETE" });
      res.end(JSON.stringify({ error: "method_not_allowed" }));
      return;
    }

    if (req.method !== "POST") {
      res.writeHead(405, { "Content-Type": "application/json", Allow: "POST, DELETE" });
      res.end(JSON.stringify({ error: "method_not_allowed" }));
      return;
    }

    const protoHeader = req.headers["mcp-protocol-version"];
    if (typeof protoHeader === "string" && !SUPPORTED_PROTOCOLS.has(protoHeader.trim())) {
      res.writeHead(400, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "unsupported_mcp_protocol_version" }));
      return;
    }

    const userId = await authenticateMcpUser(req.headers.authorization ?? "");
    if (!userId) {
      res.writeHead(401, { "Content-Type": "application/json", "WWW-Authenticate": "Bearer" });
      res.end(JSON.stringify({ error: "unauthorized" }));
      return;
    }

    let raw: Buffer;
    try {
      raw = await readBoundedBody(req, 128_000);
    } catch {
      res.writeHead(413, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ jsonrpc: "2.0", id: null, error: { code: -32600, message: "Payload too large" } }));
      return;
    }

    let parsed: unknown;
    try {
      parsed = JSON.parse(raw.toString("utf8"));
    } catch {
      res.writeHead(400, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "Parse error" } }));
      return;
    }

    try {
      const response = await handleMcpRpc(supabase, userId, parsed);
      if (response === null) {
        res.writeHead(202, { "Cache-Control": "no-store" });
        res.end();
        return;
      }
      let sessionId = String(req.headers["mcp-session-id"] ?? "");
      if (!sessionId && (parsed as Record<string, unknown>)?.method === "initialize") {
        sessionId = crypto.randomUUID();
        sessions.set(sessionId, userId);
      }
      const headers: Record<string, string> = {
        "Content-Type": "application/json",
        "Cache-Control": "no-store",
        "MCP-Protocol-Version": DEFAULT_PROTOCOL,
      };
      if (sessionId) headers["Mcp-Session-Id"] = sessionId;
      res.writeHead(200, headers);
      res.end(JSON.stringify(response));
    } catch {
      res.writeHead(500, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ jsonrpc: "2.0", id: null, error: { code: -32603, message: "Internal error" } }));
    }
    return;
  }

  res.writeHead(404, { "Content-Type": "application/json" });
  res.end(JSON.stringify({ error: "not_found" }));
});

server.requestTimeout = 30_000;
const heartbeatTimer = setInterval(sendHeartbeat, HEARTBEAT_INTERVAL_MS);

async function shutdown() {
  if (shuttingDown) return;
  shuttingDown = true;
  clearInterval(heartbeatTimer);
  await Promise.race([inflightLoop ?? Promise.resolve(), new Promise((r) => setTimeout(r, 8000))]);
  await sendHeartbeat();
  server.close(() => process.exit(0));
  setTimeout(() => process.exit(0), 3000).unref();
}

process.on("SIGTERM", () => void shutdown());
process.on("SIGINT", () => void shutdown());

server.listen(PORT, () => {
  console.log(`[jcie-worker] listening on :${PORT} (id=${WORKER_ID})`);
  void sendHeartbeat();
  inflightLoop = workerLoop();
});

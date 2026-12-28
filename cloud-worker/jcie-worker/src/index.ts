import http from "node:http";
import { createClient } from "@supabase/supabase-js";
import { timingSafeTokenEqual } from "./crypto.js";
import { handleMcpRpc } from "./mcp.js";
import { processEvent, type QueuedEvent } from "./pipeline.js";

const PORT = Number(process.env.PORT ?? "8080") || 8080;
const WORKER_ID = process.env.WORKER_ID?.trim() || `jcie-worker-${process.pid}`;
const WORKER_VERSION = process.env.WORKER_VERSION?.trim() || "1.0.0";
const POLL_INTERVAL_MS = Math.max(500, Number(process.env.POLL_INTERVAL_MS ?? "2500") || 2500);
const HEARTBEAT_INTERVAL_MS = Math.max(5000, Number(process.env.HEARTBEAT_INTERVAL_MS ?? "30000") || 30_000);
const MAX_BATCH_SIZE = Math.max(1, Math.min(Number(process.env.MAX_BATCH_SIZE ?? "10") || 10, 50));

const SUPABASE_URL = process.env.SUPABASE_URL?.trim();
const SUPABASE_SERVICE_ROLE_KEY = process.env.SUPABASE_SERVICE_ROLE_KEY?.trim();
const MCP_BEARER_TOKEN = process.env.MCP_BEARER_TOKEN?.trim() || "";

if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) {
  console.error("[jcie-worker] Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY");
  process.exit(1);
}

const supabase = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
  auth: { persistSession: false, autoRefreshToken: false },
});

let shuttingDown = false;
let lastEventAt: string | null = null;
let lastQueueLagMs = 0;

async function sendHeartbeat() {
  try {
    await supabase.from("jcie_worker_heartbeats").upsert({
      worker_id: WORKER_ID,
      role: "communication_worker",
      status: shuttingDown ? "paused" : "healthy",
      version: WORKER_VERSION,
      active_sessions: 0,
      queue_lag_ms: lastQueueLagMs,
      last_event_at: lastEventAt,
      last_heartbeat_at: new Date().toISOString(),
    });
  } catch (err) {
    console.error("[jcie-worker] heartbeat failed:", err instanceof Error ? err.message : "unknown");
  }
}

async function pollOnce() {
  const { data: claimed, error } = await supabase.rpc("jcie_claim_events", {
    p_worker_id: WORKER_ID,
    p_limit: MAX_BATCH_SIZE,
  });
  if (error || !Array.isArray(claimed) || claimed.length === 0) return;

  for (const ev of claimed as QueuedEvent[]) {
    const start = Date.now();
    try {
      await processEvent(supabase, ev);
      lastEventAt = new Date().toISOString();
      lastQueueLagMs = Date.now() - start;
    } catch (err) {
      const msg = err instanceof Error ? err.message : "processing_error";
      await supabase.rpc("jcie_fail_event", { p_event_id: ev.id, p_error: msg });
    }
  }
}

async function workerLoop() {
  while (!shuttingDown) {
    try {
      await pollOnce();
    } catch (err) {
      console.error("[jcie-worker] poll error:", err instanceof Error ? err.message : "unknown");
    }
    await new Promise((r) => setTimeout(r, POLL_INTERVAL_MS));
  }
}

const server = http.createServer(async (req, res) => {
  const path = (req.url ?? "/").split("?")[0];

  if (req.method === "GET" && path === "/health") {
    res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
    res.end(
      JSON.stringify({
        ok: true,
        worker_id: WORKER_ID,
        version: WORKER_VERSION,
        last_event_at: lastEventAt,
        mcp_enabled: MCP_BEARER_TOKEN.length >= 24,
      }),
    );
    return;
  }

  if (req.method === "POST" && path === "/mcp") {
    if (MCP_BEARER_TOKEN.length < 24) {
      res.writeHead(503, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "mcp_bearer_not_configured" }));
      return;
    }
    const auth = req.headers.authorization ?? "";
    const match = /^Bearer\s+(.+)$/i.exec(auth.trim());
    if (!match || !timingSafeTokenEqual(match[1], MCP_BEARER_TOKEN)) {
      res.writeHead(401, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "unauthorized" }));
      return;
    }

    const chunks: Buffer[] = [];
    let total = 0;
    for await (const chunk of req) {
      const b = Buffer.from(chunk);
      total += b.length;
      if (total > 128_000) {
        res.writeHead(413, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ error: "payload_too_large" }));
        return;
      }
      chunks.push(b);
    }

    try {
      const body = JSON.parse(Buffer.concat(chunks).toString("utf8"));
      const result = await handleMcpRpc(supabase, body);
      if (result === null) {
        res.writeHead(204);
        res.end();
        return;
      }
      res.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
      res.end(JSON.stringify(result));
    } catch {
      res.writeHead(400, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "invalid_json" }));
    }
    return;
  }

  res.writeHead(404, { "Content-Type": "application/json" });
  res.end(JSON.stringify({ error: "not_found" }));
});

const heartbeatTimer = setInterval(sendHeartbeat, HEARTBEAT_INTERVAL_MS);

function shutdown() {
  if (shuttingDown) return;
  shuttingDown = true;
  clearInterval(heartbeatTimer);
  void sendHeartbeat().finally(() => {
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 5000).unref();
  });
}

process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);

server.listen(PORT, () => {
  console.log(`[jcie-worker] listening on :${PORT} (id=${WORKER_ID})`);
  void sendHeartbeat();
  void workerLoop();
});

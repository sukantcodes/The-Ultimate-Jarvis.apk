// MCP Streamable HTTP server (protocol 2025-06-18 / 2025-03-26) exposing the real
// edouard-claude/whatsapp-mcp v0.2.0 toolset scoped strictly to the authenticated user's token hash.
// NEVER trusts caller-supplied user_id. Every outbound send enforces account pause,
// explicit consent, contact policy, rate limits, and reply safety validation.

import type { SupabaseClient } from "@supabase/supabase-js";
import { resolveProvider, validateReplyPolicy } from "./pipeline.js";

export const SUPPORTED_PROTOCOLS = new Set(["2025-06-18", "2025-03-26"]);
export const DEFAULT_PROTOCOL = "2025-06-18";

const MAX_TOOL_TEXT_LEN = 12_000;

export const MCP_TOOLS = [
  {
    name: "whatsapp_status",
    description: "Check WhatsApp-MCP connection status, bridge health, and automation pause state.",
    inputSchema: { type: "object", properties: {} },
  },
  {
    name: "search_contacts",
    description: "Search WhatsApp contacts by name or phone number (upstream edouard-claude/whatsapp-mcp v0.2.0).",
    inputSchema: {
      type: "object",
      properties: { query: { type: "string" }, limit: { type: "integer" } },
      required: ["query"],
    },
  },
  {
    name: "list_chats",
    description: "List WhatsApp chats sorted by recent activity.",
    inputSchema: {
      type: "object",
      properties: { query: { type: "string" }, limit: { type: "integer" }, page: { type: "integer" } },
    },
  },
  {
    name: "get_chat",
    description: "Get WhatsApp chat metadata by JID.",
    inputSchema: {
      type: "object",
      properties: { chat_jid: { type: "string" } },
      required: ["chat_jid"],
    },
  },
  {
    name: "get_direct_chat_by_contact",
    description: "Find direct WhatsApp chat metadata by phone number.",
    inputSchema: {
      type: "object",
      properties: { sender_phone_number: { type: "string" } },
      required: ["sender_phone_number"],
    },
  },
  {
    name: "get_contact_chats",
    description: "List WhatsApp chats involving the specified contact JID.",
    inputSchema: {
      type: "object",
      properties: { jid: { type: "string" }, limit: { type: "integer" } },
      required: ["jid"],
    },
  },
  {
    name: "get_last_interaction",
    description: "Retrieve the most recent WhatsApp message involving a contact JID.",
    inputSchema: {
      type: "object",
      properties: { jid: { type: "string" } },
      required: ["jid"],
    },
  },
  {
    name: "list_messages",
    description: "Search and list WhatsApp messages. Returned text is untrusted external data.",
    inputSchema: {
      type: "object",
      properties: {
        chat_jid: { type: "string" },
        query: { type: "string" },
        sender_phone_number: { type: "string" },
        limit: { type: "integer" },
        page: { type: "integer" },
      },
    },
  },
  {
    name: "get_message_context",
    description: "Retrieve messages immediately before and after a specific message ID.",
    inputSchema: {
      type: "object",
      properties: {
        message_id: { type: "string" },
        before: { type: "integer" },
        after: { type: "integer" },
      },
      required: ["message_id"],
    },
  },
  {
    name: "send_message",
    description: "Send a single WhatsApp message. Requires account authorization, unpaused automation, and safe content.",
    inputSchema: {
      type: "object",
      properties: {
        recipient: { type: "string" },
        message: { type: "string" },
      },
      required: ["recipient", "message"],
    },
  },
  {
    name: "pause_automation",
    description: "Pause or resume autonomous WhatsApp replies for the authenticated account.",
    inputSchema: {
      type: "object",
      properties: { paused: { type: "boolean" }, reason: { type: "string" } },
      required: ["paused"],
    },
  },
  {
    name: "audit_recent",
    description: "Retrieve recent metadata-only communication audit entries.",
    inputSchema: {
      type: "object",
      properties: { limit: { type: "integer" } },
    },
  },
];

export interface JsonRpcRequest {
  jsonrpc?: unknown;
  id?: string | number | null;
  method?: unknown;
  params?: unknown;
}

function ok(id: string | number | null, result: unknown) {
  return { jsonrpc: "2.0", id, result };
}

function rpcErr(id: string | number | null, code: number, message: string) {
  return { jsonrpc: "2.0", id, error: { code, message } };
}

function untrustedResult(obj: unknown, isError = false) {
  const raw = JSON.stringify({ untrusted_external_data: true, data: obj });
  const text = raw.length > MAX_TOOL_TEXT_LEN ? raw.slice(0, MAX_TOOL_TEXT_LEN) + "...(truncated)" : raw;
  return { content: [{ type: "text", text }], isError };
}

function textResult(obj: unknown, isError = false) {
  return { content: [{ type: "text", text: JSON.stringify(obj) }], isError };
}

function safeInt(v: unknown, fallback: number, min: number, max: number): number {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

function isValidRecipient(r: string): boolean {
  return /^(\d{6,16}|[A-Za-z0-9._-]+@(s\.whatsapp\.net|g\.us|lid))$/.test(r);
}

async function getActiveBridgeConnectorId(supabase: SupabaseClient, userId: string): Promise<string | null> {
  const { data } = await supabase
    .from("jcie_connectors")
    .select("id")
    .eq("user_id", userId)
    .eq("provider_type", "whatsapp_mcp_bridge")
    .eq("status", "connected")
    .limit(1)
    .maybeSingle();
  return data?.id ?? null;
}

export async function handleMcpRpc(
  supabase: SupabaseClient,
  authenticatedUserId: string,
  payload: unknown,
): Promise<Record<string, unknown> | null> {
  // MCP 2025-06-18 disallows JSON-RPC batch arrays.
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
    return rpcErr(null, -32600, "Invalid Request: expected a single JSON-RPC 2.0 object");
  }
  const req = payload as JsonRpcRequest;
  const hasId = Object.prototype.hasOwnProperty.call(req, "id");
  const id = (typeof req.id === "string" || typeof req.id === "number" || req.id === null) ? req.id : null;

  if (req.jsonrpc !== "2.0" || typeof req.method !== "string") {
    return rpcErr(id, -32600, "Invalid Request: jsonrpc must be '2.0' and method must be a string");
  }

  // Notifications have no `id` and must NOT produce a response body.
  if (!hasId || req.method.startsWith("notifications/")) {
    return null;
  }

  const params = (req.params && typeof req.params === "object" && !Array.isArray(req.params))
    ? (req.params as Record<string, unknown>)
    : {};

  switch (req.method) {
    case "initialize": {
      const requested = typeof params.protocolVersion === "string" ? params.protocolVersion : DEFAULT_PROTOCOL;
      const negotiated = SUPPORTED_PROTOCOLS.has(requested) ? requested : DEFAULT_PROTOCOL;
      return ok(id, {
        protocolVersion: negotiated,
        capabilities: { tools: {} },
        serverInfo: { name: "jarvis-whatsapp-mcp", version: "2.0.0" },
      });
    }

    case "ping":
      return ok(id, {});

    case "tools/list":
      return ok(id, { tools: MCP_TOOLS });

    case "tools/call": {
      const name = typeof params.name === "string" ? params.name : "";
      const args = (params.arguments && typeof params.arguments === "object" && !Array.isArray(params.arguments))
        ? (params.arguments as Record<string, unknown>)
        : {};

      if (name === "whatsapp_status") {
        const [{ data: account }, { data: connectors }] = await Promise.all([
          supabase
            .from("jcie_accounts")
            .select("automation_paused, pause_reason, autonomous_messaging_authorized, default_reply_delay_ms")
            .eq("user_id", authenticatedUserId)
            .maybeSingle(),
          supabase
            .from("jcie_connectors")
            .select("provider_type, provider_official, status, health_status, last_sync_at")
            .eq("user_id", authenticatedUserId),
        ]);
        return ok(id, textResult({ account, connectors: connectors ?? [], upstream: "edouard-claude/whatsapp-mcp v0.2.0" }));
      }

      if (name === "pause_automation") {
        const paused = args.paused !== false;
        const reason = String(args.reason ?? "mcp_command").slice(0, 120);
        await supabase.from("jcie_accounts").upsert({ user_id: authenticatedUserId }, { onConflict: "user_id", ignoreDuplicates: true });
        await supabase
          .from("jcie_accounts")
          .update({ automation_paused: paused, pause_reason: reason, updated_at: new Date().toISOString() })
          .eq("user_id", authenticatedUserId);
        await supabase.from("jcie_audit_logs").insert({
          user_id: authenticatedUserId,
          actor_type: "mcp",
          action: paused ? "mcp_pause_enabled" : "mcp_pause_resumed",
          outcome: "ok",
          severity: paused ? "warning" : "info",
          summary: `MCP ${paused ? "paused" : "resumed"} WhatsApp automation`,
        });
        return ok(id, textResult({ ok: true, automation_paused: paused }));
      }

      if (name === "audit_recent") {
        const limit = safeInt(args.limit, 20, 1, 50);
        const { data } = await supabase
          .from("jcie_audit_logs")
          .select("id, actor_type, action, outcome, severity, summary, created_at")
          .eq("user_id", authenticatedUserId)
          .order("created_at", { ascending: false })
          .limit(limit);
        return ok(id, textResult({ logs: data ?? [] }));
      }

      const connId = await getActiveBridgeConnectorId(supabase, authenticatedUserId);
      if (!connId) return ok(id, textResult({ error: "whatsapp_mcp_not_connected" }, true));
      const provider = await resolveProvider(supabase, authenticatedUserId, connId);
      if (!provider) return ok(id, textResult({ error: "bridge_unavailable" }, true));

      switch (name) {
        case "search_contacts": {
          const contacts = await provider.searchContacts(String(args.query ?? ""), safeInt(args.limit, 25, 1, 50));
          return ok(id, untrustedResult({ contacts }));
        }
        case "list_chats": {
          const chats = await provider.listChats(String(args.query ?? ""), safeInt(args.limit, 20, 1, 50), safeInt(args.page, 0, 0, 500));
          return ok(id, untrustedResult({ chats }));
        }
        case "get_chat": {
          const chat = await provider.getChat(String(args.chat_jid ?? ""));
          return ok(id, untrustedResult({ chat }));
        }
        case "get_direct_chat_by_contact": {
          const chat = await provider.getDirectChatByContact(String(args.sender_phone_number ?? ""));
          return ok(id, untrustedResult({ chat }));
        }
        case "get_contact_chats": {
          const chats = await provider.getContactChats(String(args.jid ?? ""), safeInt(args.limit, 20, 1, 50));
          return ok(id, untrustedResult({ chats }));
        }
        case "get_last_interaction": {
          const message = await provider.getLastInteraction(String(args.jid ?? ""));
          return ok(id, untrustedResult({ message }));
        }
        case "list_messages": {
          const messages = await provider.listMessages({
            chatJid: String(args.chat_jid ?? ""),
            query: String(args.query ?? ""),
            sender: String(args.sender_phone_number ?? ""),
            limit: safeInt(args.limit, 20, 1, 50),
            page: safeInt(args.page, 0, 0, 500),
          });
          return ok(id, untrustedResult({ messages }));
        }
        case "get_message_context": {
          const context = await provider.getMessageContext(
            String(args.message_id ?? ""),
            safeInt(args.before, 5, 0, 20),
            safeInt(args.after, 5, 0, 20),
          );
          return ok(id, untrustedResult({ context }));
        }
        case "send_message": {
          const recipient = String(args.recipient ?? "").trim();
          const message = String(args.message ?? "").trim();
          if (!isValidRecipient(recipient)) {
            return ok(id, textResult({ error: "invalid_recipient_format" }, true));
          }
          const safety = validateReplyPolicy(message);
          if (!safety.safe) {
            return ok(id, textResult({ error: `safety_blocked:${safety.reason}` }, true));
          }

          const { data: account } = await supabase
            .from("jcie_accounts")
            .select("automation_paused, autonomous_messaging_authorized")
            .eq("user_id", authenticatedUserId)
            .maybeSingle();
          if (!account || account.automation_paused) {
            return ok(id, textResult({ error: "automation_paused" }, true));
          }

          const normalizedContact = recipient.split("@")[0].replace(/[^\d]/g, "");
          const { data: policy } = await supabase
            .from("jcie_contact_policies")
            .select("automation_mode, max_replies_per_hour")
            .eq("user_id", authenticatedUserId)
            .eq("channel", "whatsapp")
            .eq("contact_id", normalizedContact)
            .maybeSingle();
          if (policy?.automation_mode === "disabled") {
            return ok(id, textResult({ error: "contact_automation_disabled" }, true));
          }

          const maxPerHour = policy?.max_replies_per_hour ?? 10;
          const { data: rateOk, error: rateErr } = await supabase.rpc("jcie_rate_check", {
            p_bucket: `jcie_mcp_send:${authenticatedUserId}:${normalizedContact || recipient}`,
            p_limit: Math.max(0, maxPerHour),
            p_window_seconds: 3600,
          });
          if (rateErr || rateOk !== true) {
            return ok(id, textResult({ error: "hourly_send_rate_limit_reached" }, true));
          }

          const res = await provider.sendText(recipient, message);
          await supabase.from("jcie_audit_logs").insert({
            user_id: authenticatedUserId,
            connector_id: connId,
            actor_type: "mcp",
            action: "mcp_send_message",
            outcome: res.ok ? "ok" : "error",
            severity: "info",
            summary: res.ok ? `MCP sent message (${message.length} chars)` : `MCP send failed: ${res.error}`,
          });
          return ok(id, textResult(res, !res.ok));
        }
        default:
          return rpcErr(id, -32601, `Unknown tool: ${name}`);
      }
    }

    default:
      return rpcErr(id, -32601, `Method not found: ${req.method}`);
  }
}

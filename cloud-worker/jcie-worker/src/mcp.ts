// Streamable HTTP MCP server endpoint (protocol 2025-06-18) exposing WhatsApp MCP tools
// to JARVIS Android's existing McpHttpClient and authorized MCP clients.

import type { SupabaseClient } from "@supabase/supabase-js";
import { resolveProvider } from "./pipeline.js";

const PROTOCOL_VERSION = "2025-06-18";

const TOOLS = [
  {
    name: "whatsapp_status",
    description: "Check WhatsApp connector status, worker health, and pause state.",
    inputSchema: { type: "object", properties: { user_id: { type: "string" } }, required: ["user_id"] },
  },
  {
    name: "whatsapp_search_contacts",
    description: "Search contacts via the active WhatsApp provider (when supported).",
    inputSchema: {
      type: "object",
      properties: { user_id: { type: "string" }, query: { type: "string" } },
      required: ["user_id", "query"],
    },
  },
  {
    name: "whatsapp_list_chats",
    description: "List recent WhatsApp chats via the active provider (when supported).",
    inputSchema: {
      type: "object",
      properties: { user_id: { type: "string" }, limit: { type: "integer" } },
      required: ["user_id"],
    },
  },
  {
    name: "whatsapp_list_messages",
    description: "List recent messages for a chat ID via the active provider (when supported).",
    inputSchema: {
      type: "object",
      properties: { user_id: { type: "string" }, chat_id: { type: "string" }, limit: { type: "integer" } },
      required: ["user_id", "chat_id"],
    },
  },
  {
    name: "whatsapp_send_message",
    description: "Send a single WhatsApp text message (bulk messaging is forbidden).",
    inputSchema: {
      type: "object",
      properties: {
        user_id: { type: "string" },
        recipient_id: { type: "string" },
        message: { type: "string" },
        authorized: { type: "boolean" },
      },
      required: ["user_id", "recipient_id", "message", "authorized"],
    },
  },
  {
    name: "whatsapp_pause_automation",
    description: "Pause or resume autonomous WhatsApp replies for an account.",
    inputSchema: {
      type: "object",
      properties: { user_id: { type: "string" }, paused: { type: "boolean" }, reason: { type: "string" } },
      required: ["user_id", "paused"],
    },
  },
  {
    name: "whatsapp_audit_recent",
    description: "Retrieve recent metadata-only communication audit entries.",
    inputSchema: {
      type: "object",
      properties: { user_id: { type: "string" }, limit: { type: "integer" } },
      required: ["user_id"],
    },
  },
];

interface JsonRpcRequest {
  jsonrpc?: string;
  id?: string | number | null;
  method?: string;
  params?: Record<string, unknown>;
}

function ok(id: string | number | null | undefined, result: unknown) {
  return { jsonrpc: "2.0", id: id ?? null, result };
}

function err(id: string | number | null | undefined, code: number, message: string) {
  return { jsonrpc: "2.0", id: id ?? null, error: { code, message } };
}

function textResult(obj: unknown, isError = false) {
  return {
    content: [{ type: "text", text: JSON.stringify(obj) }],
    isError,
  };
}

async function getActiveConnectorId(supabase: SupabaseClient, userId: string): Promise<string | null> {
  const { data } = await supabase
    .from("jcie_connectors")
    .select("id")
    .eq("user_id", userId)
    .in("provider_type", ["whatsapp_cloud_api", "whatsapp_mcp_bridge"])
    .eq("status", "connected")
    .order("provider_official", { ascending: false })
    .limit(1)
    .maybeSingle();
  return data?.id ?? null;
}

export async function handleMcpRpc(supabase: SupabaseClient, req: JsonRpcRequest) {
  switch (req.method) {
    case "initialize":
      return ok(req.id, {
        protocolVersion: PROTOCOL_VERSION,
        capabilities: { tools: {} },
        serverInfo: { name: "jarvis-whatsapp-mcp", version: "1.0.0" },
      });

    case "notifications/initialized":
      return null;

    case "tools/list":
      return ok(req.id, { tools: TOOLS });

    case "tools/call": {
      const name = String(req.params?.name ?? "");
      const args = (req.params?.arguments ?? {}) as Record<string, unknown>;
      const userId = String(args.user_id ?? "").trim();
      if (!userId) return ok(req.id, textResult({ error: "user_id required" }, true));

      switch (name) {
        case "whatsapp_status": {
          const [{ data: account }, { data: connectors }] = await Promise.all([
            supabase.from("jcie_accounts").select("automation_paused, autonomous_messaging_authorized, default_reply_delay_ms").eq("user_id", userId).maybeSingle(),
            supabase.from("jcie_connectors").select("provider_type, provider_official, status, health_status, last_sync_at").eq("user_id", userId),
          ]);
          return ok(req.id, textResult({ account, connectors: connectors ?? [] }));
        }

        case "whatsapp_search_contacts": {
          const connId = await getActiveConnectorId(supabase, userId);
          if (!connId) return ok(req.id, textResult({ error: "no_connected_whatsapp_provider" }, true));
          const provider = await resolveProvider(supabase, connId);
          if (!provider?.searchContacts) {
            return ok(req.id, textResult({ error: "search_contacts_not_supported_by_official_cloud_api" }, true));
          }
          const contacts = await provider.searchContacts(String(args.query ?? ""));
          return ok(req.id, textResult({ contacts, official: provider.official }));
        }

        case "whatsapp_list_chats": {
          const connId = await getActiveConnectorId(supabase, userId);
          if (!connId) return ok(req.id, textResult({ error: "no_connected_whatsapp_provider" }, true));
          const provider = await resolveProvider(supabase, connId);
          if (!provider?.listChats) {
            return ok(req.id, textResult({ error: "list_chats_not_supported_by_official_cloud_api" }, true));
          }
          const chats = await provider.listChats(Number(args.limit ?? 20));
          return ok(req.id, textResult({ chats, official: provider.official }));
        }

        case "whatsapp_list_messages": {
          const connId = await getActiveConnectorId(supabase, userId);
          if (!connId) return ok(req.id, textResult({ error: "no_connected_whatsapp_provider" }, true));
          const provider = await resolveProvider(supabase, connId);
          if (!provider?.listMessages) {
            return ok(req.id, textResult({ error: "list_messages_not_supported_by_official_cloud_api" }, true));
          }
          const messages = await provider.listMessages(String(args.chat_id ?? ""), Number(args.limit ?? 20));
          return ok(req.id, textResult({ messages, official: provider.official }));
        }

        case "whatsapp_send_message": {
          if (args.authorized !== true) {
            return ok(req.id, textResult({ error: "explicit_authorization_required" }, true));
          }
          const recipient = String(args.recipient_id ?? "").trim();
          const message = String(args.message ?? "").trim();
          if (!recipient || !message) {
            return ok(req.id, textResult({ error: "recipient_id_and_message_required" }, true));
          }
          const connId = await getActiveConnectorId(supabase, userId);
          if (!connId) return ok(req.id, textResult({ error: "no_connected_whatsapp_provider" }, true));
          const provider = await resolveProvider(supabase, connId);
          if (!provider) return ok(req.id, textResult({ error: "provider_unavailable" }, true));
          const res = await provider.sendText(recipient, message);
          await supabase.from("jcie_audit_logs").insert({
            user_id: userId,
            connector_id: connId,
            actor_type: "mcp",
            action: "mcp_send_message",
            outcome: res.ok ? "ok" : "error",
            severity: "info",
            summary: res.ok ? `MCP sent WhatsApp message (${message.length} chars)` : `MCP send failed: ${res.error}`,
          });
          return ok(req.id, textResult(res, !res.ok));
        }

        case "whatsapp_pause_automation": {
          const paused = args.paused !== false;
          await supabase.from("jcie_accounts").update({
            automation_paused: paused,
            pause_reason: String(args.reason ?? "mcp_command").slice(0, 120),
            updated_at: new Date().toISOString(),
          }).eq("user_id", userId);
          return ok(req.id, textResult({ ok: true, automation_paused: paused }));
        }

        case "whatsapp_audit_recent": {
          const limit = Math.max(1, Math.min(Number(args.limit ?? 20), 50));
          const { data } = await supabase
            .from("jcie_audit_logs")
            .select("id, actor_type, action, outcome, severity, summary, created_at")
            .eq("user_id", userId)
            .order("created_at", { ascending: false })
            .limit(limit);
          return ok(req.id, textResult({ logs: data ?? [] }));
        }

        default:
          return err(req.id, -32601, `Unknown tool: ${name}`);
      }
    }

    default:
      return err(req.id, -32601, `Method not found: ${req.method ?? ""}`);
  }
}

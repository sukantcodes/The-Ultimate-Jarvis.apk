// Primary WhatsApp provider abstraction backed by the hardened open-source
// edouard-claude/whatsapp-mcp v0.2.0 Go bridge (MIT License, whatsmeow MPL-2.0).
// Meta Cloud API is intentionally NOT part of the operational path.

export interface SendMessageResult {
  ok: boolean;
  providerMessageId?: string;
  deliverySupported: boolean;
  error?: string;
}

export interface ProviderHealth {
  healthy: boolean;
  connected: boolean;
  state: string;
  official: boolean;
  detail: string;
}

export interface WhatsAppProvider {
  readonly kind: "whatsapp_mcp_bridge";
  readonly official: false;
  health(): Promise<ProviderHealth>;
  sendText(recipientId: string, text: string): Promise<SendMessageResult>;
  searchContacts(query: string, limit?: number): Promise<Array<Record<string, unknown>>>;
  listChats(query?: string, limit?: number, page?: number): Promise<Array<Record<string, unknown>>>;
  getChat(jid: string): Promise<Record<string, unknown> | null>;
  getDirectChatByContact(phone: string): Promise<Record<string, unknown> | null>;
  getContactChats(jid: string, limit?: number): Promise<Array<Record<string, unknown>>>;
  getLastInteraction(jid: string): Promise<Record<string, unknown> | null>;
  listMessages(opts: { chatJid?: string; query?: string; sender?: string; limit?: number; page?: number }): Promise<Array<Record<string, unknown>>>;
  getMessageContext(messageId: string, before?: number, after?: number): Promise<Record<string, unknown> | null>;
}

function isPrivateIpv4(host: string): boolean {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(host);
  if (!m) return false;
  const octets = m.slice(1).map(Number);
  if (octets.some((n) => n < 0 || n > 255)) return true;
  const [a, b] = octets;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 100 && b >= 64 && b <= 127) return true;
  if (a === 169 && b === 254) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a >= 224) return true;
  return false;
}

export function validateBridgeOrigin(raw: string, allowInternal = false): string {
  const u = new URL(raw.trim());
  if (u.username || u.password || u.search || u.hash) {
    throw new Error("Bridge URL must not include credentials, query strings, or fragments");
  }
  if (allowInternal) {
    if (u.protocol !== "http:" && u.protocol !== "https:") {
      throw new Error("Bridge URL must use http or https");
    }
    return u.origin;
  }
  if (u.protocol !== "https:") {
    throw new Error("External bridge URL must use HTTPS");
  }
  if (u.port && u.port !== "443" && u.port !== "8443") {
    throw new Error("Only ports 443 and 8443 are permitted");
  }
  const host = u.hostname.toLowerCase().replace(/\.+$/, "");
  if (
    !host ||
    host === "localhost" ||
    host.endsWith(".localhost") ||
    host.endsWith(".local") ||
    host.endsWith(".internal") ||
    host === "metadata.google.internal" ||
    host.includes(":") ||
    /^(0x[0-9a-f]+|\d+)$/i.test(host) ||
    isPrivateIpv4(host) ||
    !host.includes(".")
  ) {
    throw new Error("Bridge host blocked by SSRF policy");
  }
  return u.origin;
}

function clamp(n: unknown, fallback: number, min: number, max: number): number {
  const v = Number(n);
  if (!Number.isFinite(v)) return fallback;
  return Math.max(min, Math.min(max, Math.round(v)));
}

/**
 * Adapter for the hardened JARVIS `whatsapp-mcp-bridge` service (upstream edouard-claude/whatsapp-mcp v0.2.0, MIT).
 * NOTE: Unofficial integration via WhatsApp Web multi-device protocol (whatsmeow, MPL-2.0).
 */
export class WhatsappMcpBridgeProvider implements WhatsAppProvider {
  readonly kind = "whatsapp_mcp_bridge" as const;
  readonly official = false as const;
  private readonly origin: string;

  constructor(
    bridgeBaseUrl: string,
    private readonly bearerToken: string,
    allowInternalOrigin = false,
  ) {
    this.origin = validateBridgeOrigin(bridgeBaseUrl, allowInternalOrigin);
  }

  private async request(path: string, init: RequestInit = {}, timeoutMs = 10_000): Promise<Response> {
    const target = new URL(path, this.origin);
    return await fetch(target.toString(), {
      ...init,
      redirect: "manual",
      signal: AbortSignal.timeout(timeoutMs),
      headers: {
        Authorization: `Bearer ${this.bearerToken}`,
        Accept: "application/json",
        ...(init.headers ?? {}),
      },
    });
  }

  async health(): Promise<ProviderHealth> {
    try {
      const resp = await this.request("/health");
      if (!resp.ok) {
        return { healthy: false, connected: false, state: "error", official: false, detail: `Bridge HTTP ${resp.status}` };
      }
      const data = (await resp.json().catch(() => ({}))) as { state?: string; whatsapp_connected?: boolean; last_error?: string };
      const connected = Boolean(data.whatsapp_connected);
      const state = connected ? "connected" : String(data.state ?? "disconnected");
      return {
        healthy: true,
        connected,
        state,
        official: false,
        detail: connected ? "WhatsApp-MCP bridge connected" : data.last_error || `Bridge state: ${state}`,
      };
    } catch {
      return { healthy: false, connected: false, state: "error", official: false, detail: "Bridge unreachable" };
    }
  }

  async sendText(recipientId: string, text: string): Promise<SendMessageResult> {
    try {
      const resp = await this.request("/api/send", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ recipient: recipientId, message: text.slice(0, 4096) }),
      }, 15_000);
      if (!resp.ok) {
        return { ok: false, deliverySupported: false, error: `Bridge send HTTP ${resp.status}` };
      }
      const data = (await resp.json().catch(() => ({}))) as { success?: boolean; message_id?: string; message?: string };
      if (data.success === false) {
        return { ok: false, deliverySupported: false, error: data.message ?? "Bridge send rejected" };
      }
      return { ok: true, providerMessageId: data.message_id, deliverySupported: false };
    } catch {
      return { ok: false, deliverySupported: false, error: "Network error calling WhatsApp-MCP bridge" };
    }
  }

  async searchContacts(query: string, limit = 25): Promise<Array<Record<string, unknown>>> {
    const qs = new URLSearchParams({ q: query.slice(0, 80), limit: String(clamp(limit, 25, 1, 50)) });
    const resp = await this.request(`/api/contacts?${qs.toString()}`);
    if (!resp.ok) throw new Error(`search_contacts HTTP ${resp.status}`);
    const data = (await resp.json()) as { contacts?: Array<Record<string, unknown>> };
    return data.contacts ?? [];
  }

  async listChats(query = "", limit = 20, page = 0): Promise<Array<Record<string, unknown>>> {
    const qs = new URLSearchParams({
      q: query.slice(0, 80),
      limit: String(clamp(limit, 20, 1, 50)),
      page: String(clamp(page, 0, 0, 500)),
    });
    const resp = await this.request(`/api/chats?${qs.toString()}`);
    if (!resp.ok) throw new Error(`list_chats HTTP ${resp.status}`);
    const data = (await resp.json()) as { chats?: Array<Record<string, unknown>> };
    return data.chats ?? [];
  }

  async getChat(jid: string): Promise<Record<string, unknown> | null> {
    const resp = await this.request(`/api/chat?${new URLSearchParams({ jid }).toString()}`);
    if (resp.status === 404) return null;
    if (!resp.ok) throw new Error(`get_chat HTTP ${resp.status}`);
    const data = (await resp.json()) as { chat?: Record<string, unknown> };
    return data.chat ?? null;
  }

  async getDirectChatByContact(phone: string): Promise<Record<string, unknown> | null> {
    const resp = await this.request(`/api/direct-chat?${new URLSearchParams({ phone }).toString()}`);
    if (resp.status === 404) return null;
    if (!resp.ok) throw new Error(`get_direct_chat HTTP ${resp.status}`);
    const data = (await resp.json()) as { chat?: Record<string, unknown> };
    return data.chat ?? null;
  }

  async getContactChats(jid: string, limit = 20): Promise<Array<Record<string, unknown>>> {
    const qs = new URLSearchParams({ jid, limit: String(clamp(limit, 20, 1, 50)) });
    const resp = await this.request(`/api/contact-chats?${qs.toString()}`);
    if (!resp.ok) throw new Error(`get_contact_chats HTTP ${resp.status}`);
    const data = (await resp.json()) as { chats?: Array<Record<string, unknown>> };
    return data.chats ?? [];
  }

  async getLastInteraction(jid: string): Promise<Record<string, unknown> | null> {
    const resp = await this.request(`/api/last-interaction?${new URLSearchParams({ jid }).toString()}`);
    if (!resp.ok) throw new Error(`get_last_interaction HTTP ${resp.status}`);
    const data = (await resp.json()) as { message?: Record<string, unknown> | null };
    return data.message ?? null;
  }

  async listMessages(opts: { chatJid?: string; query?: string; sender?: string; limit?: number; page?: number }): Promise<Array<Record<string, unknown>>> {
    const qs = new URLSearchParams({
      chat_jid: (opts.chatJid ?? "").slice(0, 80),
      query: (opts.query ?? "").slice(0, 120),
      sender: (opts.sender ?? "").slice(0, 80),
      limit: String(clamp(opts.limit, 20, 1, 50)),
      page: String(clamp(opts.page, 0, 0, 500)),
    });
    const resp = await this.request(`/api/messages?${qs.toString()}`);
    if (!resp.ok) throw new Error(`list_messages HTTP ${resp.status}`);
    const data = (await resp.json()) as { messages?: Array<Record<string, unknown>> };
    return data.messages ?? [];
  }

  async getMessageContext(messageId: string, before = 5, after = 5): Promise<Record<string, unknown> | null> {
    const qs = new URLSearchParams({
      id: messageId.slice(0, 128),
      before: String(clamp(before, 5, 0, 20)),
      after: String(clamp(after, 5, 0, 20)),
    });
    const resp = await this.request(`/api/message-context?${qs.toString()}`);
    if (resp.status === 404) return null;
    if (!resp.ok) throw new Error(`get_message_context HTTP ${resp.status}`);
    return (await resp.json()) as Record<string, unknown>;
  }
}

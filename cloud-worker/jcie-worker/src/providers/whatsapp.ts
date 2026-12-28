// Provider abstraction so JARVIS Communication Core is decoupled from any single WhatsApp backend.
// Official Meta WhatsApp Business Cloud API is recommended for compliance and reliability.
// Unofficial community MCP bridges (e.g. lharries/whatsapp-mcp / whatsmeow) are clearly marked
// unofficial: true and require explicit user risk acknowledgment.

export interface SendMessageResult {
  ok: boolean;
  providerMessageId?: string;
  deliverySupported: boolean;
  error?: string;
}

export interface ProviderHealth {
  healthy: boolean;
  connected: boolean;
  official: boolean;
  detail: string;
}

export interface WhatsAppProvider {
  readonly kind: "whatsapp_cloud_api" | "whatsapp_mcp_bridge";
  readonly official: boolean;
  health(): Promise<ProviderHealth>;
  sendText(recipientId: string, text: string): Promise<SendMessageResult>;
  listChats?(limit: number): Promise<Array<{ id: string; label: string; lastMessageAt?: string }>>;
  searchContacts?(query: string): Promise<Array<{ id: string; label: string }>>;
  listMessages?(chatId: string, limit: number): Promise<Array<{ id: string; fromSelf: boolean; text: string; timestamp?: string }>>;
}

export class MetaCloudApiProvider implements WhatsAppProvider {
  readonly kind = "whatsapp_cloud_api" as const;
  readonly official = true;

  constructor(
    private readonly phoneNumberId: string,
    private readonly accessToken: string,
    private readonly graphVersion = "v21.0",
  ) {}

  async health(): Promise<ProviderHealth> {
    try {
      const resp = await fetch(
        `https://graph.facebook.com/${this.graphVersion}/${encodeURIComponent(this.phoneNumberId)}?fields=display_phone_number,quality_rating`,
        { headers: { Authorization: `Bearer ${this.accessToken}` } },
      );
      if (!resp.ok) {
        return { healthy: false, connected: false, official: true, detail: `Graph API HTTP ${resp.status}` };
      }
      return { healthy: true, connected: true, official: true, detail: "Official Meta Cloud API verified" };
    } catch {
      return { healthy: false, connected: false, official: true, detail: "Meta Graph API unreachable" };
    }
  }

  async sendText(recipientId: string, text: string): Promise<SendMessageResult> {
    try {
      const resp = await fetch(
        `https://graph.facebook.com/${this.graphVersion}/${encodeURIComponent(this.phoneNumberId)}/messages`,
        {
          method: "POST",
          headers: {
            Authorization: `Bearer ${this.accessToken}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            messaging_product: "whatsapp",
            recipient_type: "individual",
            to: recipientId,
            type: "text",
            text: { preview_url: false, body: text.slice(0, 4096) },
          }),
        },
      );
      if (!resp.ok) {
        return { ok: false, deliverySupported: true, error: `Meta Cloud API HTTP ${resp.status}` };
      }
      const data = (await resp.json().catch(() => ({}))) as { messages?: Array<{ id?: string }> };
      return {
        ok: true,
        providerMessageId: data.messages?.[0]?.id,
        deliverySupported: true,
      };
    } catch {
      return { ok: false, deliverySupported: true, error: "Network error sending via Meta Cloud API" };
    }
  }
}

/**
 * Adapter for self-hosted community WhatsApp MCP bridges (e.g. whatsmeow / lharries/whatsapp-mcp
 * wrapped behind an authenticated HTTPS bridge endpoint).
 * NOTE: Unofficial integration — WhatsApp Web protocol changes may break it and Meta terms
 * may restrict automated personal accounts.
 */
export class UnofficialMcpBridgeProvider implements WhatsAppProvider {
  readonly kind = "whatsapp_mcp_bridge" as const;
  readonly official = false;

  constructor(
    private readonly bridgeBaseUrl: string,
    private readonly bearerToken: string,
  ) {}

  private url(path: string): string {
    return `${this.bridgeBaseUrl.replace(/\/+$/, "")}${path}`;
  }

  private headers(): Record<string, string> {
    return {
      Authorization: `Bearer ${this.bearerToken}`,
      "Content-Type": "application/json",
    };
  }

  async health(): Promise<ProviderHealth> {
    try {
      const resp = await fetch(this.url("/health"), { headers: this.headers() });
      if (!resp.ok) {
        return { healthy: false, connected: false, official: false, detail: `Bridge HTTP ${resp.status}` };
      }
      const data = (await resp.json().catch(() => ({}))) as { whatsapp_connected?: boolean };
      return {
        healthy: true,
        connected: Boolean(data.whatsapp_connected),
        official: false,
        detail: data.whatsapp_connected
          ? "Unofficial bridge connected (session active)"
          : "Unofficial bridge online — QR pairing required",
      };
    } catch {
      return { healthy: false, connected: false, official: false, detail: "Bridge unreachable" };
    }
  }

  async sendText(recipientId: string, text: string): Promise<SendMessageResult> {
    try {
      const resp = await fetch(this.url("/api/send"), {
        method: "POST",
        headers: this.headers(),
        body: JSON.stringify({ recipient: recipientId, message: text.slice(0, 4096) }),
      });
      if (!resp.ok) {
        return { ok: false, deliverySupported: false, error: `Bridge send HTTP ${resp.status}` };
      }
      const data = (await resp.json().catch(() => ({}))) as { message_id?: string };
      return { ok: true, providerMessageId: data.message_id, deliverySupported: false };
    } catch {
      return { ok: false, deliverySupported: false, error: "Network error calling MCP bridge" };
    }
  }

  async listChats(limit: number) {
    const resp = await fetch(this.url(`/api/chats?limit=${Math.max(1, Math.min(limit, 50))}`), {
      headers: this.headers(),
    });
    if (!resp.ok) return [];
    const data = (await resp.json().catch(() => ({}))) as { chats?: Array<{ id: string; label: string; lastMessageAt?: string }> };
    return data.chats ?? [];
  }

  async searchContacts(query: string) {
    const resp = await fetch(this.url(`/api/contacts?q=${encodeURIComponent(query.slice(0, 80))}`), {
      headers: this.headers(),
    });
    if (!resp.ok) return [];
    const data = (await resp.json().catch(() => ({}))) as { contacts?: Array<{ id: string; label: string }> };
    return data.contacts ?? [];
  }

  async listMessages(chatId: string, limit: number) {
    const resp = await fetch(
      this.url(`/api/messages?chat_id=${encodeURIComponent(chatId)}&limit=${Math.max(1, Math.min(limit, 50))}`),
      { headers: this.headers() },
    );
    if (!resp.ok) return [];
    const data = (await resp.json().catch(() => ({}))) as {
      messages?: Array<{ id: string; fromSelf: boolean; text: string; timestamp?: string }>;
    };
    return data.messages ?? [];
  }
}

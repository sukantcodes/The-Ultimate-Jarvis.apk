import { getDb, isDatabaseConfigured, schema } from "@/db";
import { getRuntimeConfig } from "./config";

/** Sends a real-time owner alert (Discord / Slack / Telegram-compatible webhook JSON). */
export async function sendOwnerAlert(title: string, lines: string[]): Promise<void> {
  const cfg = getRuntimeConfig();
  if (!cfg.ownerAlertWebhookUrl) return;
  const text = `**${title}**\n${lines.join("\n")}`;
  try {
    await fetch(cfg.ownerAlertWebhookUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ content: text, text }),
    });
  } catch {
    // Non-blocking best-effort alert.
  }
}

/** Sends a deduplicated transactional email via Resend when RESEND_API_KEY is configured. */
export async function sendTransactionalEmail(params: {
  userId?: string | null;
  to: string;
  subject: string;
  html: string;
  templateKey: string;
  dedupeKey: string;
}): Promise<boolean> {
  const cfg = getRuntimeConfig();
  if (!cfg.resendApiKey || !params.to.includes("@")) return false;

  if (isDatabaseConfigured()) {
    try {
      const db = getDb();
      const inserted = await db
        .insert(schema.emailLog)
        .values({
          userId: params.userId ?? null,
          recipientEmail: params.to.toLowerCase(),
          templateKey: params.templateKey,
          dedupeKey: params.dedupeKey,
          status: "queued",
        })
        .onConflictDoNothing()
        .returning({ id: schema.emailLog.id });
      if (inserted.length === 0) return false; // Already sent for this dedupe key
    } catch {
      return false;
    }
  }

  try {
    const res = await fetch("https://api.resend.com/emails", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${cfg.resendApiKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        from: cfg.resendFromEmail,
        to: [params.to],
        subject: params.subject,
        html: params.html,
      }),
    });
    return res.ok;
  } catch {
    return false;
  }
}

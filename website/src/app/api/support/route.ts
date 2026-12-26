import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { sendOwnerAlert } from "@/lib/notifications";
import { createTicketSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const user = await authenticateSupabaseRequest(req).catch(() => null);
  let parsed;
  try {
    parsed = createTicketSchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (!parsed.success) {
    return NextResponse.json(
      { ok: false, error: "invalid_input", message: parsed.error.issues[0]?.message ?? "Please complete your message." },
      { status: 400 }
    );
  }
  if (!user && !parsed.data.email) {
    return NextResponse.json(
      { ok: false, error: "email_required", message: "Please provide your email so we can reply." },
      { status: 400 }
    );
  }
  if (!isDatabaseConfigured()) {
    return NextResponse.json({ ok: false, error: "db_unavailable", message: "Support queue is offline right now." }, { status: 503 });
  }
  const db = getDb();
  const [ticket] = await db
    .insert(schema.supportTickets)
    .values({
      userId: user?.id ?? null,
      email: parsed.data.email || user?.email || "",
      orderId: parsed.data.orderId || null,
      category: parsed.data.category,
      message: parsed.data.message,
      appVersion: parsed.data.appVersion,
      status: "open",
    })
    .returning();

  void sendOwnerAlert("JARVIS Support Ticket", [
    `Category: ${parsed.data.category}`,
    `Email: ${ticket.email || "guest"}`,
    `Message: ${parsed.data.message.slice(0, 180)}`,
  ]);

  return NextResponse.json({ ok: true, ticketId: ticket.id, message: "Ticket received! We'll reply shortly." });
}

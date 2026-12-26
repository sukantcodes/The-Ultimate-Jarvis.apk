import { eq } from "drizzle-orm";
import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { requireAdminSession } from "@/lib/auth";
import { logAdminAction } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function PATCH(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });

  const body = (await req.json().catch(() => ({}))) as { id?: string; status?: string; adminNote?: string };
  if (!body.id || !["open", "in_progress", "resolved", "closed"].includes(body.status ?? "")) {
    return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
  }
  await getDb()
    .update(schema.supportTickets)
    .set({ status: body.status!, adminNote: body.adminNote ?? "", updatedAt: new Date() })
    .where(eq(schema.supportTickets.id, body.id));
  await logAdminAction(session.ownerUserId, "ticket.updated", "support_ticket", body.id, body);
  return NextResponse.json({ ok: true });
}

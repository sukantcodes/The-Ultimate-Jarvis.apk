import { and, eq } from "drizzle-orm";
import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { registerUserDevice } from "@/lib/service";
import { deviceRegisterSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  let parsed;
  try {
    parsed = deviceRegisterSchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (!parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
  const result = await registerUserDevice({ userId: user.id, email: user.email, ...parsed.data });
  return NextResponse.json({ ok: result.allowed, ...result }, { status: result.allowed ? 200 : 403 });
}

export async function DELETE(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });
  const url = new URL(req.url);
  const installId = url.searchParams.get("installId")?.trim() ?? "";
  if (!installId) return NextResponse.json({ ok: false, error: "missing_install_id" }, { status: 400 });
  const db = getDb();
  await db
    .update(schema.userDevices)
    .set({ revokedAt: new Date() })
    .where(and(eq(schema.userDevices.userId, user.id), eq(schema.userDevices.installId, installId)));
  return NextResponse.json({ ok: true });
}

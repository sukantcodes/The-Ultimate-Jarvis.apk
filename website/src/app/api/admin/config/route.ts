import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { requireAdminSession } from "@/lib/auth";
import { logAdminAction } from "@/lib/service";
import { configUpdateSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });
  const parsed = configUpdateSchema.safeParse(await req.json().catch(() => null));
  if (!parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });

  const db = getDb();
  await db
    .insert(schema.appConfig)
    .values({
      key: parsed.data.key,
      valueJson: parsed.data.value ?? null,
      updatedBy: session.ownerUserId,
      updatedAt: new Date(),
    })
    .onConflictDoUpdate({
      target: schema.appConfig.key,
      set: {
        valueJson: parsed.data.value ?? null,
        updatedBy: session.ownerUserId,
        updatedAt: new Date(),
      },
    });
  await logAdminAction(session.ownerUserId, "config.updated", "app_config", parsed.data.key, {
    value: parsed.data.value,
  });
  return NextResponse.json({ ok: true });
}

import { desc, eq } from "drizzle-orm";
import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { requireAdminSession } from "@/lib/auth";
import { logAdminAction } from "@/lib/service";
import { createPromoSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function GET(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: true, promos: [] });
  const promos = await getDb().select().from(schema.promoCodes).orderBy(desc(schema.promoCodes.createdAt));
  return NextResponse.json({ ok: true, promos });
}

export async function POST(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });
  const parsed = createPromoSchema.safeParse(await req.json().catch(() => null));
  if (!parsed.success) {
    return NextResponse.json({ ok: false, error: "invalid_input", message: parsed.error.issues[0]?.message }, { status: 400 });
  }
  const d = parsed.data;
  await getDb()
    .insert(schema.promoCodes)
    .values({
      code: d.code,
      description: d.description,
      grantType: d.grantType,
      discountValue: d.discountValue,
      currency: d.currency ?? null,
      stackableWithYearly: d.stackableWithYearly,
      maxRedemptions: d.maxRedemptions ?? null,
      expiresAt: d.expiresAt ? new Date(d.expiresAt) : null,
      isActive: d.isActive,
      createdBy: session.ownerUserId,
    })
    .onConflictDoUpdate({
      target: schema.promoCodes.code,
      set: {
        description: d.description,
        grantType: d.grantType,
        discountValue: d.discountValue,
        currency: d.currency ?? null,
        stackableWithYearly: d.stackableWithYearly,
        maxRedemptions: d.maxRedemptions ?? null,
        expiresAt: d.expiresAt ? new Date(d.expiresAt) : null,
        isActive: d.isActive,
      },
    });
  await logAdminAction(session.ownerUserId, "promo.upsert", "promo_code", d.code, d);
  return NextResponse.json({ ok: true });
}

export async function PATCH(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });
  const body = (await req.json().catch(() => ({}))) as { code?: string; isActive?: boolean };
  if (!body.code || typeof body.isActive !== "boolean") {
    return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
  }
  await getDb()
    .update(schema.promoCodes)
    .set({ isActive: body.isActive })
    .where(eq(schema.promoCodes.code, body.code.toUpperCase()));
  await logAdminAction(session.ownerUserId, "promo.toggle", "promo_code", body.code, { isActive: body.isActive });
  return NextResponse.json({ ok: true });
}

import { and, eq } from "drizzle-orm";
import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { requireAdminSession } from "@/lib/auth";
import { logAdminAction } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function PATCH(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });

  const body = (await req.json().catch(() => ({}))) as {
    type?: "price" | "feature";
    priceId?: string;
    amountMinor?: number;
    compareAtMinor?: number | null;
    planCode?: "free" | "pro";
    featureKey?: string;
    enabled?: boolean;
    limitValue?: number | null;
  };

  const db = getDb();
  const isNonNegativeNumber = (v: unknown): v is number => typeof v === "number" && Number.isFinite(v) && v >= 0;

  if (body.type === "price" && typeof body.priceId === "string" && body.priceId) {
    if (!isNonNegativeNumber(body.amountMinor)) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
    if (body.compareAtMinor !== undefined && body.compareAtMinor !== null && !isNonNegativeNumber(body.compareAtMinor)) {
      return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
    }
    const updated = await db
      .update(schema.planPrices)
      .set({
        amountMinor: Math.round(body.amountMinor),
        compareAtMinor:
          body.compareAtMinor === null ? null : typeof body.compareAtMinor === "number" ? Math.round(body.compareAtMinor) : undefined,
        updatedAt: new Date(),
      })
      .where(eq(schema.planPrices.id, body.priceId))
      .returning({ id: schema.planPrices.id });
    if (updated.length === 0) return NextResponse.json({ ok: false, error: "price_not_found" }, { status: 404 });
    await logAdminAction(session.ownerUserId, "plan.price_updated", "plan_price", body.priceId, body);
    return NextResponse.json({ ok: true });
  }

  if (body.type === "feature" && (body.planCode === "free" || body.planCode === "pro") && typeof body.featureKey === "string" && body.featureKey) {
    if (body.enabled === undefined && body.limitValue === undefined) {
      return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
    }
    if (body.enabled !== undefined && typeof body.enabled !== "boolean") {
      return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
    }
    if (
      body.limitValue !== undefined &&
      body.limitValue !== null &&
      (typeof body.limitValue !== "number" || !Number.isInteger(body.limitValue) || body.limitValue < 0)
    ) {
      return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
    }
    const [plan] = await db.select().from(schema.plans).where(eq(schema.plans.code, body.planCode));
    if (!plan) return NextResponse.json({ ok: false, error: "plan_not_found" }, { status: 404 });
    const updated = await db
      .update(schema.planFeatures)
      .set({
        enabled: typeof body.enabled === "boolean" ? body.enabled : undefined,
        limitValue: body.limitValue === undefined ? undefined : body.limitValue,
      })
      .where(and(eq(schema.planFeatures.planId, plan.id), eq(schema.planFeatures.featureKey, body.featureKey)))
      .returning({ featureKey: schema.planFeatures.featureKey });
    if (updated.length === 0) return NextResponse.json({ ok: false, error: "feature_not_found" }, { status: 404 });
    await logAdminAction(session.ownerUserId, "plan.feature_updated", "plan_feature", `${body.planCode}:${body.featureKey}`, body);
    return NextResponse.json({ ok: true });
  }

  return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
}

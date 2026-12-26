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
  if (body.type === "price" && body.priceId && typeof body.amountMinor === "number" && body.amountMinor >= 0) {
    await db
      .update(schema.planPrices)
      .set({
        amountMinor: Math.round(body.amountMinor),
        compareAtMinor:
          body.compareAtMinor === null ? null : typeof body.compareAtMinor === "number" ? Math.round(body.compareAtMinor) : undefined,
        updatedAt: new Date(),
      })
      .where(eq(schema.planPrices.id, body.priceId));
    await logAdminAction(session.ownerUserId, "plan.price_updated", "plan_price", body.priceId, body);
    return NextResponse.json({ ok: true });
  }

  if (body.type === "feature" && body.planCode && body.featureKey) {
    const [plan] = await db.select().from(schema.plans).where(eq(schema.plans.code, body.planCode));
    if (!plan) return NextResponse.json({ ok: false, error: "plan_not_found" }, { status: 404 });
    await db
      .update(schema.planFeatures)
      .set({
        enabled: typeof body.enabled === "boolean" ? body.enabled : undefined,
        limitValue: body.limitValue === undefined ? undefined : body.limitValue,
      })
      .where(and(eq(schema.planFeatures.planId, plan.id), eq(schema.planFeatures.featureKey, body.featureKey)));
    await logAdminAction(session.ownerUserId, "plan.feature_updated", "plan_feature", `${body.planCode}:${body.featureKey}`, body);
    return NextResponse.json({ ok: true });
  }

  return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
}

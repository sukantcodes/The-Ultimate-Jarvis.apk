import { eq, sql } from "drizzle-orm";
import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { getRuntimeConfig } from "@/lib/config";
import { computeStackedPeriodEnd } from "@/lib/entitlements";
import { sendOwnerAlert } from "@/lib/notifications";
import { getPaymentProvider } from "@/lib/payments/provider";
import { getOrSyncUserEntitlement } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function POST(req: Request, context: { params: Promise<{ provider: string }> }) {
  const { provider: providerCode } = await context.params;
  const rawBody = await req.text();
  const provider = getPaymentProvider(providerCode);
  const cfg = getRuntimeConfig();

  const event = await provider.verifyWebhook(req, rawBody, cfg.paymentWebhookSecret);
  if (!event.valid) {
    return NextResponse.json({ ok: false, error: "invalid_signature" }, { status: 401 });
  }
  if (!isDatabaseConfigured()) {
    return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });
  }

  const db = getDb();
  const inserted = await db
    .insert(schema.webhookEvents)
    .values({
      providerCode: provider.code,
      externalEventId: event.externalEventId,
      signatureValid: true,
      payloadJson: event.payload,
      status: "received",
    })
    .onConflictDoNothing()
    .returning();

  if (inserted.length === 0) {
    return NextResponse.json({ ok: true, duplicate: true });
  }

  if (event.eventType === "payment.paid" && event.orderId) {
    const [order] = await db.select().from(schema.orders).where(eq(schema.orders.id, event.orderId));
    if (order && order.status !== "paid") {
      const now = new Date();
      await db.transaction(async (tx) => {
        await tx
          .update(schema.orders)
          .set({ status: "paid", providerPaymentId: event.providerPaymentId ?? null, paidAt: now, updatedAt: now })
          .where(eq(schema.orders.id, order.id));

        const [existingEnt] = await tx
          .select()
          .from(schema.entitlements)
          .where(eq(schema.entitlements.userId, order.userId))
          .for("update");
        const isPerm = Boolean(existingEnt?.isPermanent);
        const newEnd = isPerm ? null : computeStackedPeriodEnd(existingEnt?.currentPeriodEnd ?? null, order.durationDays, now);

        await tx
          .insert(schema.entitlements)
          .values({
            userId: order.userId,
            emailSnapshot: order.emailSnapshot,
            planCode: "pro",
            status: "active",
            billingInterval: order.interval,
            currency: order.currency,
            source: "gateway",
            sourceRef: order.id,
            isPermanent: isPerm,
            currentPeriodStart: existingEnt?.currentPeriodStart ?? now,
            currentPeriodEnd: newEnd,
            version: existingEnt ? existingEnt.version + 1 : 1,
            updatedAt: now,
          })
          .onConflictDoUpdate({
            target: schema.entitlements.userId,
            set: {
              planCode: "pro",
              status: "active",
              billingInterval: order.interval,
              currency: order.currency,
              source: existingEnt?.source === "owner_permanent" ? "owner_permanent" : "gateway",
              sourceRef: order.id,
              isPermanent: isPerm,
              currentPeriodEnd: newEnd,
              graceUntil: null,
              version: sql`${schema.entitlements.version} + 1`,
              updatedAt: now,
            },
          });

        const seqRes = await tx.execute(sql`select nextval('public.jarvis_invoice_seq')::bigint as num`);
        const seqNum = String((seqRes.rows[0] as { num?: string } | undefined)?.num ?? "1").padStart(4, "0");
        await tx.insert(schema.invoices).values({
          invoiceNumber: `JAR-${now.getUTCFullYear()}-${seqNum}`,
          orderId: order.id,
          userId: order.userId,
          buyerEmail: order.emailSnapshot,
          totalMinor: order.totalMinor,
          currency: order.currency,
        });
      });
      await getOrSyncUserEntitlement({ userId: order.userId, email: order.emailSnapshot });
      void sendOwnerAlert("JARVIS Pro Payment Confirmed", [`Order: ${order.id}`, `Email: ${order.emailSnapshot}`]);
    }
  }

  await db
    .update(schema.webhookEvents)
    .set({ status: "processed" })
    .where(eq(schema.webhookEvents.id, inserted[0].id));
  return NextResponse.json({ ok: true });
}

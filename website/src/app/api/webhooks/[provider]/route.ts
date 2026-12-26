import { and, eq, sql } from "drizzle-orm";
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

  let eventRow = inserted[0];
  if (!eventRow) {
    const [existing] = await db
      .select()
      .from(schema.webhookEvents)
      .where(
        and(
          eq(schema.webhookEvents.providerCode, provider.code),
          eq(schema.webhookEvents.externalEventId, event.externalEventId)
        )
      );
    if (!existing) {
      return NextResponse.json({ ok: false, error: "webhook_event_missing" }, { status: 500 });
    }
    // Only a finished event is a real duplicate. A "received" or "failed" row left by an
    // earlier crashed attempt must be processed again, or the paid order is lost.
    if (existing.status === "processed" || existing.status === "ignored") {
      return NextResponse.json({ ok: true, duplicate: true });
    }
    eventRow = existing;
  }

  try {
    if (event.eventType === "payment.paid" && event.orderId) {
      const orderId = event.orderId;
      const now = new Date();
      const paidOrders: Array<{ userId: string; emailSnapshot: string }> = [];

      await db.transaction(async (tx) => {
        const [order] = await tx
          .select()
          .from(schema.orders)
          .where(eq(schema.orders.id, orderId))
          .for("update");
        if (!order || order.status === "paid") return;
        paidOrders.push({ userId: order.userId, emailSnapshot: order.emailSnapshot });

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

        if (order.promoCode) {
          // Count each paid discount promo once so maxRedemptions and admin usage stay truthful.
          const promoInserted = await tx
            .insert(schema.promoRedemptions)
            .values({ promoCode: order.promoCode, userId: order.userId, orderId: order.id, redeemedAt: now })
            .onConflictDoNothing()
            .returning({ id: schema.promoRedemptions.id });
          if (promoInserted.length > 0) {
            await tx
              .update(schema.promoCodes)
              .set({ redeemedCount: sql`${schema.promoCodes.redeemedCount} + 1` })
              .where(eq(schema.promoCodes.code, order.promoCode));
          }
        }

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

      for (const paid of paidOrders) {
        await getOrSyncUserEntitlement({ userId: paid.userId, email: paid.emailSnapshot });
        void sendOwnerAlert("JARVIS Pro Payment Confirmed", [`Order: ${orderId}`, `Email: ${paid.emailSnapshot}`]);
      }
    }

    await db
      .update(schema.webhookEvents)
      .set({ status: "processed", errorMessage: null, processedAt: new Date() })
      .where(eq(schema.webhookEvents.id, eventRow.id));
    return NextResponse.json({ ok: true });
  } catch (err) {
    console.error("webhook processing failed:", err);
    const message = err instanceof Error ? err.message.slice(0, 500) : "Webhook processing failed.";
    await db
      .update(schema.webhookEvents)
      .set({ status: "failed", errorMessage: message, processedAt: new Date() })
      .where(eq(schema.webhookEvents.id, eventRow.id))
      .catch(() => undefined);
    return NextResponse.json({ ok: false, error: "processing_failed" }, { status: 500 });
  }
}

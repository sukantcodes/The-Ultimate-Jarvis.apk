import { NextResponse } from "next/server";
import { verifyIncomingBridge } from "@/lib/auth";
import {
  adminCreateActivationKeys,
  adminGetOverview,
  adminListActivationKeys,
  adminMutateEntitlement,
  adminUpdateActivationKey,
  createCheckoutOrder,
  getOrSyncUserEntitlement,
  getPublicPlans,
  getUserBillingHistory,
  previewPromoCode,
  redeemActivationKey,
  redeemFreeDaysPromo,
  registerUserDevice,
  ServiceError,
  startFreeTrial,
} from "@/lib/service";
import {
  createKeysSchema,
  entitlementMutationSchema,
  previewPromoSchema,
  updateKeySchema,
} from "@/lib/validation";

export const dynamic = "force-dynamic";

/**
 * HMAC-signed server-to-server bridge called exclusively by Supabase Edge Functions
 * (`pro-bridge` & `owner-dashboard`). Never exposed to direct untrusted browser calls.
 */
export async function POST(req: Request) {
  const rawBody = await req.text();
  if (!verifyIncomingBridge(req, rawBody)) {
    return NextResponse.json({ ok: false, error: "invalid_bridge_signature" }, { status: 401 });
  }

  let body: Record<string, unknown>;
  try {
    body = JSON.parse(rawBody) as Record<string, unknown>;
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }

  const action = typeof body.action === "string" ? body.action : "";
  const userId = typeof body.userId === "string" ? body.userId.trim() : "";
  const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const displayName = typeof body.displayName === "string" ? body.displayName.trim() : "";
  const emailVerified = Boolean(body.emailVerified);

  try {
    switch (action) {
      case "plans":
        return NextResponse.json({ ok: true, ...(await getPublicPlans()) });

      case "status": {
        if (!userId) return NextResponse.json({ ok: false, error: "missing_user" }, { status: 400 });
        const [{ entitlement, signedToken }, history, catalog] = await Promise.all([
          getOrSyncUserEntitlement({ userId, email, displayName }),
          getUserBillingHistory(userId),
          getPublicPlans(),
        ]);
        return NextResponse.json({ ok: true, entitlement, signedToken, catalog, ...history });
      }

      case "start_trial": {
        if (!userId) return NextResponse.json({ ok: false, error: "missing_user" }, { status: 400 });
        const entitlement = await startFreeTrial({
          userId,
          email,
          emailVerified,
          installId: typeof body.installId === "string" ? body.installId : "",
        });
        return NextResponse.json({ ok: true, entitlement, message: "Free trial activated!" });
      }

      case "redeem_key": {
        if (!userId) return NextResponse.json({ ok: false, error: "missing_user" }, { status: 400 });
        const rawKey = typeof body.key === "string" ? body.key : "";
        const res = await redeemActivationKey({
          rawKey,
          userId,
          email,
          installId: typeof body.installId === "string" ? body.installId : "",
        });
        return NextResponse.json({ ok: true, ...res });
      }

      case "preview_promo": {
        const parsed = previewPromoSchema.safeParse(body);
        if (!parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
        return NextResponse.json({ ok: true, preview: await previewPromoCode(parsed.data) });
      }

      case "redeem_promo": {
        if (!userId) return NextResponse.json({ ok: false, error: "missing_user" }, { status: 400 });
        const code = typeof body.code === "string" ? body.code : "";
        return NextResponse.json({ ok: true, ...(await redeemFreeDaysPromo({ code, userId, email })) });
      }

      case "create_checkout": {
        if (!userId) return NextResponse.json({ ok: false, error: "missing_user" }, { status: 400 });
        const res = await createCheckoutOrder({
          userId,
          email,
          interval: body.interval === "year" ? "year" : "month",
          currency: body.currency === "USD" ? "USD" : "INR",
          promoCode: typeof body.promoCode === "string" ? body.promoCode : undefined,
          acceptedNoRefundPolicy: body.acceptedNoRefundPolicy === true,
        });
        return NextResponse.json({ ok: true, ...res });
      }

      case "register_device": {
        if (!userId) return NextResponse.json({ ok: false, error: "missing_user" }, { status: 400 });
        const res = await registerUserDevice({
          userId,
          email,
          installId: typeof body.installId === "string" ? body.installId : "",
          deviceLabel: typeof body.deviceLabel === "string" ? body.deviceLabel : "Android Device",
          platform: "android",
          appVersion: typeof body.appVersion === "string" ? body.appVersion : "",
        });
        return NextResponse.json({ ok: res.allowed, ...res });
      }

      // Owner-dashboard authenticated server actions (caller already verified owner password & session in Supabase)
      case "owner_summary":
        return NextResponse.json({ ok: true, ...(await adminGetOverview()) });

      case "owner_list_keys":
        return NextResponse.json({
          ok: true,
          keys: await adminListActivationKeys({
            status: typeof body.status === "string" ? body.status : undefined,
            search: typeof body.search === "string" ? body.search : undefined,
          }),
        });

      case "owner_create_keys": {
        const parsed = createKeysSchema.safeParse(body);
        if (!parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
        const res = await adminCreateActivationKeys(String(body.actorId ?? "owner-app"), parsed.data);
        return NextResponse.json({ ok: true, ...res });
      }

      case "owner_update_key": {
        const keyId = typeof body.keyId === "string" ? body.keyId : "";
        const parsed = updateKeySchema.safeParse(body);
        if (!keyId || !parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
        return NextResponse.json(await adminUpdateActivationKey(String(body.actorId ?? "owner-app"), keyId, parsed.data));
      }

      case "owner_mutate_entitlement": {
        const parsed = entitlementMutationSchema.safeParse(body);
        if (!parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
        const entitlement = await adminMutateEntitlement(String(body.actorId ?? "owner-app"), parsed.data);
        return NextResponse.json({ ok: true, entitlement });
      }

      default:
        return NextResponse.json({ ok: false, error: "unknown_action" }, { status: 400 });
    }
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    console.error("bridge error:", err);
    return NextResponse.json({ ok: false, error: "bridge_error", message: "Internal bridge error." }, { status: 500 });
  }
}

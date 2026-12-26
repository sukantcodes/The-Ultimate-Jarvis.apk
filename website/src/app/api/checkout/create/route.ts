import { NextResponse } from "next/server";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { createCheckoutOrder, ServiceError } from "@/lib/service";
import { checkoutCreateSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) return NextResponse.json({ ok: false, error: "unauthorized", message: "Please sign in first." }, { status: 401 });
  let parsed;
  try {
    parsed = checkoutCreateSchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (!parsed.success) {
    return NextResponse.json(
      { ok: false, error: "invalid_input", message: parsed.error.issues[0]?.message ?? "Invalid checkout request." },
      { status: 400 }
    );
  }
  try {
    const result = await createCheckoutOrder({
      userId: user.id,
      email: user.email,
      interval: parsed.data.interval,
      currency: parsed.data.currency,
      promoCode: parsed.data.promoCode || undefined,
      acceptedNoRefundPolicy: parsed.data.acceptedNoRefundPolicy,
    });
    return NextResponse.json({ ok: true, ...result });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "checkout_failed", message: "Could not create order." }, { status: 500 });
  }
}

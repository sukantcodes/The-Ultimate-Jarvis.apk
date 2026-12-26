import { NextResponse } from "next/server";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { redeemFreeDaysPromo, ServiceError } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) return NextResponse.json({ ok: false, error: "unauthorized", message: "Please sign in first." }, { status: 401 });
  let code = "";
  try {
    const body = (await req.json()) as Record<string, unknown>;
    code = typeof body.code === "string" ? body.code.trim() : "";
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (code.length < 2 || code.length > 32) {
    return NextResponse.json({ ok: false, error: "invalid_code", message: "Enter a valid promo code." }, { status: 400 });
  }
  try {
    const result = await redeemFreeDaysPromo({ code, userId: user.id, email: user.email });
    return NextResponse.json({ ok: true, ...result });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "redeem_failed", message: "Could not redeem promo." }, { status: 500 });
  }
}

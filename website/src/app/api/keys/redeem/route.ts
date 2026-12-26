import { NextResponse } from "next/server";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { redeemActivationKey, ServiceError } from "@/lib/service";
import { redeemKeySchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) return NextResponse.json({ ok: false, error: "unauthorized", message: "Please sign in first." }, { status: 401 });

  let parsed;
  try {
    parsed = redeemKeySchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json", message: "Invalid request body." }, { status: 400 });
  }
  if (!parsed.success) {
    return NextResponse.json(
      { ok: false, error: "invalid_input", message: "Enter a valid key (JRV-PRO-XXXX-XXXX-XXXX)." },
      { status: 400 }
    );
  }

  try {
    const result = await redeemActivationKey({
      rawKey: parsed.data.key,
      userId: user.id,
      email: user.email,
      installId: parsed.data.installId,
    });
    return NextResponse.json({ ok: true, ...result });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "redeem_failed", message: "Failed to activate key." }, { status: 500 });
  }
}

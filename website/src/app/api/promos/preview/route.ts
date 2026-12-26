import { NextResponse } from "next/server";
import { previewPromoCode, ServiceError } from "@/lib/service";
import { previewPromoSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  let parsed;
  try {
    parsed = previewPromoSchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (!parsed.success) return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
  try {
    const preview = await previewPromoCode(parsed.data);
    return NextResponse.json({ ok: true, preview });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "preview_failed" }, { status: 500 });
  }
}

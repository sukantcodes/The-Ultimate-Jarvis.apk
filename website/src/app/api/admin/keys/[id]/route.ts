import { NextResponse } from "next/server";
import { requireAdminSession } from "@/lib/auth";
import { adminUpdateActivationKey, ServiceError } from "@/lib/service";
import { updateKeySchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function PATCH(req: Request, context: { params: Promise<{ id: string }> }) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  const { id } = await context.params;
  let parsed;
  try {
    parsed = updateKeySchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (!parsed.success) {
    return NextResponse.json({ ok: false, error: "invalid_input" }, { status: 400 });
  }
  try {
    await adminUpdateActivationKey(session.ownerUserId, id, parsed.data);
    return NextResponse.json({ ok: true });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "update_key_failed" }, { status: 500 });
  }
}

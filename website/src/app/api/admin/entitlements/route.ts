import { NextResponse } from "next/server";
import { requireAdminSession } from "@/lib/auth";
import { adminMutateEntitlement, ServiceError } from "@/lib/service";
import { entitlementMutationSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  const parsed = entitlementMutationSchema.safeParse(await req.json().catch(() => null));
  if (!parsed.success) {
    return NextResponse.json({ ok: false, error: "invalid_input", message: parsed.error.issues[0]?.message }, { status: 400 });
  }
  try {
    const entitlement = await adminMutateEntitlement(session.ownerUserId, parsed.data);
    return NextResponse.json({ ok: true, entitlement });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "mutation_failed" }, { status: 500 });
  }
}

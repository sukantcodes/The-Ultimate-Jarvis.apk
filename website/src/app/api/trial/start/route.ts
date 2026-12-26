import { NextResponse } from "next/server";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { ServiceError, startFreeTrial } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });

  let installId = "";
  try {
    const body = (await req.json().catch(() => ({}))) as Record<string, unknown>;
    if (typeof body.installId === "string") installId = body.installId.trim().slice(0, 128);
  } catch {
    installId = "";
  }

  try {
    const entitlement = await startFreeTrial({
      userId: user.id,
      email: user.email,
      emailVerified: user.emailVerified,
      installId,
    });
    return NextResponse.json({ ok: true, entitlement, message: "Free trial activated!" });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "trial_failed", message: "Could not start trial." }, { status: 500 });
  }
}

import { NextResponse } from "next/server";
import { authenticateSupabaseRequest } from "@/lib/auth";
import { getOrSyncUserEntitlement, getUserBillingHistory } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function GET(req: Request) {
  const user = await authenticateSupabaseRequest(req);
  if (!user) {
    return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  }
  try {
    const [{ entitlement, signedToken }, history] = await Promise.all([
      getOrSyncUserEntitlement({ userId: user.id, email: user.email, displayName: user.displayName }),
      getUserBillingHistory(user.id),
    ]);
    return NextResponse.json({ ok: true, entitlement, signedToken, ...history });
  } catch (err) {
    console.error("entitlement GET error:", err);
    return NextResponse.json({ ok: false, error: "entitlement_failed" }, { status: 500 });
  }
}

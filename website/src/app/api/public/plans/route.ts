import { NextResponse } from "next/server";
import { getPublicPlans } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function GET() {
  try {
    const data = await getPublicPlans();
    return NextResponse.json({ ok: true, ...data }, { headers: { "Cache-Control": "public, s-maxage=60, stale-while-revalidate=300" } });
  } catch (err) {
    console.error("public/plans error:", err);
    return NextResponse.json({ ok: false, error: "failed_to_load_plans" }, { status: 500 });
  }
}

import { NextResponse } from "next/server";
import { requireAdminSession } from "@/lib/auth";
import { adminGetOverview } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function GET(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  const overview = await adminGetOverview();
  return NextResponse.json({ ok: true, ...overview });
}

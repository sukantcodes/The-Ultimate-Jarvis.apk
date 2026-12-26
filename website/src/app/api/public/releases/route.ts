import { NextResponse } from "next/server";
import { getPublicReleases } from "@/lib/service";

export const dynamic = "force-dynamic";

export async function GET() {
  try {
    const releases = await getPublicReleases();
    return NextResponse.json({ ok: true, releases }, { headers: { "Cache-Control": "public, s-maxage=60, stale-while-revalidate=300" } });
  } catch (err) {
    console.error("public/releases error:", err);
    return NextResponse.json({ ok: false, error: "failed_to_load_releases" }, { status: 500 });
  }
}

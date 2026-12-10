import { NextResponse } from "next/server";
import { z } from "zod";
import { createSupabaseAdminClient } from "@/lib/supabase/admin";
import { requestIp, sameOrigin, sha256 } from "@/lib/security";

const bodySchema = z.object({
  event: z.enum(["page_view", "download_click", "outbound_github"]),
  path: z.string().regex(/^\/[A-Za-z0-9_./-]{0,240}$/),
  referrer: z.string().url().max(500).optional(),
});

export async function POST(request: Request) {
  if (!sameOrigin(request)) return NextResponse.json({}, { status: 403 });
  const admin = createSupabaseAdminClient();
  const parsed = bodySchema.safeParse(await request.json().catch(() => null));
  if (!admin || !parsed.success) return NextResponse.json({}, { status: 204 });

  let referrerHost = null;
  try {
    referrerHost = parsed.data.referrer ? new URL(parsed.data.referrer).host : null;
  } catch {
    // Referrer is optional analytics metadata, so malformed values are discarded.
    referrerHost = null;
  }

  const day = new Date().toISOString().slice(0, 10);
  const sessionHash = sha256(`${day}:${requestIp(request)}:${request.headers.get("user-agent") || ""}`);
  await admin.from("website_analytics_events").insert({
    event_name: parsed.data.event,
    path: parsed.data.path,
    referrer_host: referrerHost,
    session_hash: sessionHash,
  });
  return NextResponse.json({}, { status: 202 });
}

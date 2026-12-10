import { NextResponse } from "next/server";
import { z } from "zod";
import { createSupabaseAdminClient } from "@/lib/supabase/admin";
import { randomToken, requestIp, sameOrigin, sha256 } from "@/lib/security";

const payload = z.object({
  category: z.enum(["installation","account","voice","ai","study","automation","bug","privacy","other"]),
  email: z.string().email().max(254), subject: z.string().trim().min(3).max(160), description: z.string().trim().min(20).max(5000),
  appVersion: z.string().trim().max(40).optional(), androidVersion: z.string().trim().max(40).optional(), website: z.string().max(0).optional(),
});

export async function POST(request: Request) {
  if (!sameOrigin(request)) return NextResponse.json({ error: "invalid_origin" }, { status: 403 });
  const admin = createSupabaseAdminClient();
  if (!admin) return NextResponse.json({ error: "support_unavailable" }, { status: 503 });
  const parsed = payload.safeParse(await request.json().catch(() => null));
  if (!parsed.success || parsed.data.website) return NextResponse.json({ error: "invalid_request" }, { status: 400 });
  const ip = requestIp(request), ipHash = sha256(`${process.env.TURNSTILE_SECRET_KEY || "jarvis-support"}:${ip}`);
  const since = new Date(Date.now() - 60 * 60 * 1000).toISOString();
  const { count } = await admin.from("website_support_requests").select("id", { count: "exact", head: true }).eq("ip_hash", ipHash).gte("created_at", since);
  if ((count ?? 0) >= 5) return NextResponse.json({ error: "rate_limited" }, { status: 429, headers: { "Retry-After": "3600" } });
  const token = randomToken();
  const { data, error } = await admin.from("website_support_requests").insert({ category: parsed.data.category, email: parsed.data.email.toLowerCase(), subject: parsed.data.subject, description: parsed.data.description, app_version: parsed.data.appVersion || null, android_version: parsed.data.androidVersion || null, tracking_token_hash: sha256(token), ip_hash: ipHash, user_agent: request.headers.get("user-agent")?.slice(0,500) || null }).select("ticket_number").single();
  if (error) return NextResponse.json({ error: "submit_failed" }, { status: 500 });
  return NextResponse.json({ ok: true, ticket: `JAR-${data.ticket_number}`, trackingToken: token }, { status: 201 });
}

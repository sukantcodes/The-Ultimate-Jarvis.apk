import { NextResponse } from "next/server";
import { ADMIN_COOKIE_NAME, authenticateSupabaseRequest, loginAdminWithPassword } from "@/lib/auth";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  let password = "";
  try {
    const body = (await req.json()) as Record<string, unknown>;
    password = typeof body.password === "string" ? body.password : "";
  } catch {
    return NextResponse.json({ ok: false, error: "Invalid request." }, { status: 400 });
  }

  const supabaseUser = await authenticateSupabaseRequest(req).catch(() => null);
  const res = await loginAdminWithPassword(req, password, supabaseUser?.id ?? "env-owner");
  if (!res.ok) {
    return NextResponse.json({ ok: false, error: res.error }, { status: res.status });
  }

  const response = NextResponse.json({ ok: true, expiresAt: res.expiresAt });
  response.cookies.set(ADMIN_COOKIE_NAME, res.token, {
    httpOnly: true,
    sameSite: "lax",
    secure: process.env.NODE_ENV === "production",
    path: "/",
    maxAge: 30 * 60,
  });
  return response;
}

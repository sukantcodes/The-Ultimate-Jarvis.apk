import { NextResponse } from "next/server";
import { ADMIN_COOKIE_NAME, revokeAdminSession } from "@/lib/auth";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  await revokeAdminSession(req);
  const response = NextResponse.json({ ok: true });
  response.cookies.set(ADMIN_COOKIE_NAME, "", { httpOnly: true, path: "/", maxAge: 0 });
  return response;
}

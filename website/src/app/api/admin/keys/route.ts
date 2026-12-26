import { NextResponse } from "next/server";
import { requireAdminSession } from "@/lib/auth";
import { adminCreateActivationKeys, adminListActivationKeys, ServiceError } from "@/lib/service";
import { createKeysSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function GET(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  const url = new URL(req.url);
  const status = url.searchParams.get("status") ?? "all";
  const search = url.searchParams.get("search") ?? "";
  const keys = await adminListActivationKeys({ status, search });
  return NextResponse.json({ ok: true, keys });
}

export async function POST(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  let parsed;
  try {
    parsed = createKeysSchema.safeParse(await req.json());
  } catch {
    return NextResponse.json({ ok: false, error: "invalid_json" }, { status: 400 });
  }
  if (!parsed.success) {
    return NextResponse.json(
      { ok: false, error: "invalid_input", message: parsed.error.issues[0]?.message ?? "Invalid key configuration." },
      { status: 400 }
    );
  }
  try {
    const result = await adminCreateActivationKeys(session.ownerUserId, parsed.data);
    return NextResponse.json({ ok: true, ...result });
  } catch (err) {
    if (err instanceof ServiceError) {
      return NextResponse.json({ ok: false, error: err.code, message: err.message }, { status: err.status });
    }
    return NextResponse.json({ ok: false, error: "create_keys_failed" }, { status: 500 });
  }
}

import { eq } from "drizzle-orm";
import { NextResponse } from "next/server";
import { getDb, isDatabaseConfigured, schema } from "@/db";
import { requireAdminSession } from "@/lib/auth";
import { logAdminAction } from "@/lib/service";
import { createReleaseSchema } from "@/lib/validation";

export const dynamic = "force-dynamic";

export async function POST(req: Request) {
  const session = await requireAdminSession(req);
  if (!session) return NextResponse.json({ ok: false, error: "unauthorized" }, { status: 401 });
  if (!isDatabaseConfigured()) return NextResponse.json({ ok: false, error: "db_unavailable" }, { status: 503 });

  const parsed = createReleaseSchema.safeParse(await req.json().catch(() => null));
  if (!parsed.success) {
    return NextResponse.json({ ok: false, error: "invalid_input", message: parsed.error.issues[0]?.message }, { status: 400 });
  }

  const db = getDb();
  const d = parsed.data;
  if (d.isLatest) {
    await db.update(schema.releases).set({ isLatest: false }).where(eq(schema.releases.channel, d.channel));
  }
  await db
    .insert(schema.releases)
    .values({
      versionName: d.versionName,
      versionCode: d.versionCode,
      channel: d.channel,
      downloadUrl: d.downloadUrl,
      sha256: d.sha256,
      sizeBytes: d.sizeBytes,
      minAndroidSdk: d.minAndroidSdk,
      changelogMd: d.changelogMd,
      isLatest: d.isLatest,
    })
    .onConflictDoUpdate({
      target: schema.releases.versionCode,
      set: {
        versionName: d.versionName,
        channel: d.channel,
        downloadUrl: d.downloadUrl,
        sha256: d.sha256,
        sizeBytes: d.sizeBytes,
        minAndroidSdk: d.minAndroidSdk,
        changelogMd: d.changelogMd,
        isLatest: d.isLatest,
      },
    });
  await logAdminAction(session.ownerUserId, "release.published", "release", String(d.versionCode), d);
  return NextResponse.json({ ok: true });
}

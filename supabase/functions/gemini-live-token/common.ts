import { createClient } from "npm:@supabase/supabase-js@2.45.4";

export interface AuthedUser {
  id: string;
}

export function adminClient() {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new Error("Missing Supabase service environment");
  return createClient(url, key, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

export function clientIp(req: Request): string | null {
  const raw = req.headers.get("x-forwarded-for");
  if (!raw) return null;
  const parts = raw.split(",").map((s) => s.trim()).filter(Boolean);
  const last = parts.length > 0 ? parts[parts.length - 1] : "";
  return /^[0-9a-fA-F:.]{2,45}$/.test(last) ? last : null;
}

export async function authenticate(req: Request, admin: ReturnType<typeof adminClient>): Promise<AuthedUser | null> {
  const auth = req.headers.get("authorization") ?? "";
  const match = /^Bearer\s+(.+)$/i.exec(auth.trim());
  if (!match || match[1].length < 16) return null;
  const { data, error } = await admin.auth.getUser(match[1]);
  if (error || !data?.user?.id) return null;
  return { id: data.user.id };
}

export async function isAccessBlocked(
  admin: ReturnType<typeof adminClient>,
  userId: string,
  req: Request,
): Promise<boolean> {
  const ip = clientIp(req);
  const checks = [
    admin.from("access_blocks").select("id").eq("block_type", "user").eq("target_value", userId).limit(1),
  ];
  if (ip) checks.push(admin.from("access_blocks").select("id").eq("block_type", "ip").eq("target_value", ip).limit(1));
  const results = await Promise.all(checks);
  return results.some((r) => Array.isArray(r.data) && r.data.length > 0);
}

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}

export function sanitizeText(value: unknown, maxLen: number): string {
  if (typeof value !== "string") return "";
  return value.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, "").trim().slice(0, maxLen);
}

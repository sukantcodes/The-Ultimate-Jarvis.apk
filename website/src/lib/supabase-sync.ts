import { getRuntimeConfig } from "./config";
import type { ResolvedEntitlement } from "./entitlements";

/**
 * Syncs authoritative Neon entitlement & usage quota limits back into Supabase
 * (`public.user_entitlements` mirror + `public.user_usage_limits`).
 * Fails softly if SUPABASE_SERVICE_ROLE_KEY is unset so local/staging Neon works independently.
 */
export async function syncEntitlementToSupabase(ent: ResolvedEntitlement): Promise<boolean> {
  const cfg = getRuntimeConfig();
  if (!cfg.supabaseUrl || !cfg.supabaseServiceRoleKey) return false;
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(ent.userId)) {
    return false;
  }

  const headers = {
    apikey: cfg.supabaseServiceRoleKey,
    Authorization: `Bearer ${cfg.supabaseServiceRoleKey}`,
    "Content-Type": "application/json",
    Prefer: "resolution=merge-duplicates,return=minimal",
  };

  try {
    const mirrorPromise = fetch(`${cfg.supabaseUrl}/rest/v1/user_entitlements?on_conflict=user_id`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        user_id: ent.userId,
        plan_code: ent.planCode,
        status: ent.status,
        source: ent.source,
        is_permanent: ent.isPermanent,
        is_founder: ent.isFounder,
        current_period_end: ent.currentPeriodEnd,
        grace_until: ent.graceUntil,
        daily_quota: ent.dailyQuota,
        monthly_quota: ent.monthlyQuota,
        version: ent.version,
        synced_at: new Date().toISOString(),
      }),
    });

    const quotaPromise = fetch(`${cfg.supabaseUrl}/rest/v1/user_usage_limits?on_conflict=user_id`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        user_id: ent.userId,
        daily_limit: ent.dailyQuota,
        monthly_limit: ent.monthlyQuota,
        updated_at: new Date().toISOString(),
      }),
    });

    const [mRes, qRes] = await Promise.allSettled([mirrorPromise, quotaPromise]);
    return mRes.status === "fulfilled" && mRes.value.ok && qRes.status === "fulfilled" && qRes.value.ok;
  } catch {
    return false;
  }
}

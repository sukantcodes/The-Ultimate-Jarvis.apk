-- Read-only mirror of authoritative Neon JARVIS Pro entitlements.
-- Updated exclusively by server-side Neon sync / pro-bridge (service_role).
-- Every basic feature remains Free; permanent owner Pro accounts are enforced via env allowlist.

create table if not exists public.user_entitlements (
  user_id uuid primary key references auth.users(id) on delete cascade,
  plan_code text not null default 'free' check (plan_code in ('free', 'pro')),
  status text not null default 'active' check (status in ('active', 'trialing', 'grace_period', 'canceled', 'expired', 'revoked')),
  source text not null default 'free',
  is_permanent boolean not null default false,
  is_founder boolean not null default false,
  current_period_end timestamptz,
  grace_until timestamptz,
  daily_quota bigint not null default 100 check (daily_quota >= 0),
  monthly_quota bigint not null default 500 check (monthly_quota >= 0),
  version bigint not null default 1,
  synced_at timestamptz not null default now()
);

create index if not exists user_entitlements_plan_status_idx on public.user_entitlements(plan_code, status);

alter table public.user_entitlements enable row level security;
alter table public.user_entitlements force row level security;

revoke all on public.user_entitlements from public, anon, authenticated;
grant select on public.user_entitlements to authenticated;

drop policy if exists user_entitlements_select_own on public.user_entitlements;
create policy user_entitlements_select_own
  on public.user_entitlements
  for select
  to authenticated
  using (auth.uid() = user_id);

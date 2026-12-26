-- JARVIS Pro Subscriptions — Neon Serverless Postgres Schema & Initial Seed
-- Fully idempotent: safe to run on a fresh Neon branch or re-run after updates.
-- Policy: EVERY basic JARVIS feature is available in the Free plan.
-- Permanent Owner Pro accounts are enforced via OWNER_PERMANENT_PRO_EMAILS / OWNER_PERMANENT_PRO_USER_IDS.

create extension if not exists pgcrypto;

create sequence if not exists public.jarvis_invoice_seq start with 1 increment by 1;

create table if not exists public.plans (
  id uuid primary key default gen_random_uuid(),
  code text not null unique check (code in ('free', 'pro')),
  name text not null,
  tagline text not null default '',
  description text not null default '',
  is_active boolean not null default true,
  sort_order integer not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.plan_prices (
  id uuid primary key default gen_random_uuid(),
  plan_id uuid not null references public.plans(id) on delete cascade,
  interval text not null check (interval in ('month', 'year')),
  duration_days integer not null check (duration_days > 0),
  currency text not null check (currency in ('INR', 'USD')),
  amount_minor integer not null check (amount_minor >= 0),
  compare_at_minor integer,
  gateway_price_ref text,
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (plan_id, interval, currency)
);

create table if not exists public.plan_features (
  plan_id uuid not null references public.plans(id) on delete cascade,
  feature_key text not null,
  category text not null default 'Core',
  display_label text not null,
  description text not null default '',
  enabled boolean not null default true,
  limit_value bigint,
  sort_order integer not null default 0,
  primary key (plan_id, feature_key)
);

create table if not exists public.app_config (
  key text primary key,
  value_json jsonb not null,
  description text not null default '',
  updated_by text,
  updated_at timestamptz not null default now()
);

create table if not exists public.entitlements (
  user_id text primary key,
  email_snapshot text not null default '',
  display_name_snapshot text not null default '',
  plan_code text not null default 'free' check (plan_code in ('free', 'pro')),
  status text not null default 'active' check (status in ('active', 'trialing', 'grace_period', 'canceled', 'expired', 'revoked')),
  billing_interval text,
  currency text,
  source text not null default 'free',
  source_ref text,
  is_permanent boolean not null default false,
  is_founder boolean not null default false,
  auto_renew boolean not null default false,
  cancel_at_period_end boolean not null default false,
  price_lock_minor integer,
  referred_by text,
  current_period_start timestamptz,
  current_period_end timestamptz,
  grace_until timestamptz,
  trial_used_at timestamptz,
  note text not null default '',
  version bigint not null default 1,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists entitlements_plan_status_idx on public.entitlements(plan_code, status);
create index if not exists entitlements_email_idx on public.entitlements(email_snapshot);

create table if not exists public.entitlement_events (
  id uuid primary key default gen_random_uuid(),
  user_id text not null,
  event_type text not null,
  actor_type text not null check (actor_type in ('user', 'owner', 'webhook', 'system')),
  actor_id text not null default '',
  previous_state jsonb,
  new_state jsonb,
  reason text not null default '',
  idempotency_key text unique,
  created_at timestamptz not null default now()
);

create index if not exists entitlement_events_user_created_idx on public.entitlement_events(user_id, created_at desc);

create table if not exists public.activation_keys (
  id uuid primary key default gen_random_uuid(),
  key_hash text not null unique,
  key_prefix text not null,
  key_plaintext_admin text,
  batch_id text not null default '',
  label text not null default '',
  notes text not null default '',
  plan_code text not null default 'pro' check (plan_code in ('pro')),
  is_lifetime boolean not null default false,
  duration_days integer check (duration_days is null or duration_days > 0),
  grants_founder_badge boolean not null default false,
  max_redemptions integer not null default 1 check (max_redemptions >= 1),
  redeemed_count integer not null default 0 check (redeemed_count >= 0),
  bound_email text,
  expires_at timestamptz,
  status text not null default 'active' check (status in ('active', 'paused', 'revoked')),
  created_by text not null default 'owner',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists activation_keys_status_idx on public.activation_keys(status);
create index if not exists activation_keys_batch_idx on public.activation_keys(batch_id);

create table if not exists public.activation_key_redemptions (
  id uuid primary key default gen_random_uuid(),
  key_id uuid not null references public.activation_keys(id) on delete cascade,
  user_id text not null,
  email_snapshot text not null default '',
  install_id text not null default '',
  granted_days integer,
  granted_permanent boolean not null default false,
  previous_period_end timestamptz,
  new_period_end timestamptz,
  revoked_at timestamptz,
  redeemed_at timestamptz not null default now(),
  unique (key_id, user_id)
);

create index if not exists activation_key_redemptions_user_idx on public.activation_key_redemptions(user_id);

create table if not exists public.promo_codes (
  code text primary key,
  description text not null default '',
  grant_type text not null check (grant_type in ('percent_off', 'fixed_off', 'free_days')),
  discount_value integer not null check (discount_value > 0),
  currency text check (currency is null or currency in ('INR', 'USD')),
  stackable_with_yearly boolean not null default false,
  max_redemptions integer check (max_redemptions is null or max_redemptions >= 1),
  redeemed_count integer not null default 0 check (redeemed_count >= 0),
  expires_at timestamptz,
  is_active boolean not null default true,
  created_by text not null default 'owner',
  created_at timestamptz not null default now()
);

create table if not exists public.promo_redemptions (
  id uuid primary key default gen_random_uuid(),
  promo_code text not null references public.promo_codes(code) on delete cascade,
  user_id text not null,
  order_id uuid,
  redeemed_at timestamptz not null default now(),
  unique (promo_code, user_id)
);

create table if not exists public.orders (
  id uuid primary key default gen_random_uuid(),
  user_id text not null,
  email_snapshot text not null default '',
  plan_price_id uuid references public.plan_prices(id) on delete set null,
  plan_code text not null default 'pro',
  interval text not null check (interval in ('month', 'year')),
  duration_days integer not null check (duration_days > 0),
  promo_code text,
  subtotal_minor integer not null check (subtotal_minor >= 0),
  discount_minor integer not null default 0 check (discount_minor >= 0),
  total_minor integer not null check (total_minor >= 0),
  currency text not null check (currency in ('INR', 'USD')),
  provider_code text not null default 'pending_free_gateway',
  provider_order_id text,
  provider_payment_id text,
  status text not null default 'pending' check (status in ('pending', 'awaiting_verification', 'paid', 'failed', 'refunded', 'expired')),
  accepted_no_refund_policy boolean not null default false,
  metadata jsonb not null default '{}'::jsonb,
  paid_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists orders_user_created_idx on public.orders(user_id, created_at desc);

create table if not exists public.webhook_events (
  id uuid primary key default gen_random_uuid(),
  provider_code text not null,
  external_event_id text not null,
  signature_valid boolean not null default false,
  payload_json jsonb not null,
  status text not null default 'received' check (status in ('received', 'processed', 'ignored', 'failed')),
  error_message text,
  processed_at timestamptz not null default now(),
  unique (provider_code, external_event_id)
);

create table if not exists public.user_devices (
  id uuid primary key default gen_random_uuid(),
  user_id text not null,
  install_id text not null,
  device_label text not null default 'Android Device',
  platform text not null default 'android' check (platform in ('android', 'web')),
  app_version text not null default '',
  last_seen_at timestamptz not null default now(),
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  unique (user_id, install_id)
);

create table if not exists public.trial_claims (
  id uuid primary key default gen_random_uuid(),
  user_id text not null unique,
  email_hash_sha256 text not null,
  install_id_hash_sha256 text not null default '',
  claimed_at timestamptz not null default now()
);

-- One free trial per canonical email: the unique index closes the concurrent-claim race.
-- Keep the earliest claim when older duplicate rows exist, then swap the plain index.
delete from public.trial_claims t
using public.trial_claims keep
where t.email_hash_sha256 = keep.email_hash_sha256
  and (keep.claimed_at < t.claimed_at or (keep.claimed_at = t.claimed_at and keep.id < t.id));
drop index if exists public.trial_claims_email_hash_idx;
create unique index if not exists trial_claims_email_hash_uidx on public.trial_claims(email_hash_sha256);

create table if not exists public.invoices (
  id uuid primary key default gen_random_uuid(),
  invoice_number text not null unique,
  order_id uuid references public.orders(id) on delete set null,
  user_id text not null,
  buyer_name text not null default '',
  buyer_email text not null default '',
  country_code text not null default '',
  tax_amount_minor integer not null default 0,
  total_minor integer not null,
  currency text not null,
  issued_at timestamptz not null default now()
);

create table if not exists public.releases (
  id uuid primary key default gen_random_uuid(),
  version_name text not null,
  version_code integer not null unique,
  channel text not null default 'stable' check (channel in ('stable', 'beta')),
  download_url text not null,
  sha256 text not null default '',
  size_bytes bigint not null default 0,
  min_android_sdk integer not null default 26,
  changelog_md text not null default '',
  is_latest boolean not null default false,
  published_at timestamptz not null default now()
);

create table if not exists public.support_tickets (
  id uuid primary key default gen_random_uuid(),
  user_id text,
  email text not null default '',
  order_id text,
  category text not null default 'billing',
  message text not null,
  app_version text not null default '',
  status text not null default 'open' check (status in ('open', 'in_progress', 'resolved', 'closed')),
  admin_note text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists support_tickets_status_idx on public.support_tickets(status);

create table if not exists public.email_log (
  id uuid primary key default gen_random_uuid(),
  user_id text,
  recipient_email text not null,
  template_key text not null,
  dedupe_key text not null unique,
  status text not null default 'sent',
  sent_at timestamptz not null default now()
);

create table if not exists public.admin_sessions (
  id uuid primary key default gen_random_uuid(),
  token_hash text not null unique,
  owner_user_id text not null,
  expires_at timestamptz not null,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.admin_lockouts (
  lock_key text primary key,
  failures integer not null default 0,
  locked_until timestamptz,
  updated_at timestamptz not null default now()
);

create table if not exists public.admin_audit_log (
  id uuid primary key default gen_random_uuid(),
  actor_id text not null,
  action text not null,
  target_type text not null,
  target_id text not null default '',
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists admin_audit_log_created_idx on public.admin_audit_log(created_at desc);

-- Seed Plans (idempotent)
insert into public.plans (code, name, tagline, description, is_active, sort_order)
values
  ('free', 'JARVIS Free', 'Every basic feature, free forever', 'Voice, wake word, ChatBox, phone control, core themes & orbs, local skills, and unlimited BYOK API keys — no credit card required.', true, 1),
  ('pro', 'JARVIS Pro', 'Prepaid Power Pass — no auto-debit', 'Unlock expanded quotas, unlimited agent team runs, automations, MCP connectors, cloud sync, all 30 voices, exclusive Pro orbs & 4K scenes.', true, 2)
on conflict (code) do update set
  name = excluded.name,
  tagline = excluded.tagline,
  description = excluded.description,
  updated_at = now();

-- Seed Prepaid Pass Prices (INR paise & USD cents)
with free_p as (select id from public.plans where code = 'free'),
     pro_p as (select id from public.plans where code = 'pro')
insert into public.plan_prices (plan_id, interval, duration_days, currency, amount_minor, compare_at_minor, is_active)
select id, 'month', 30, 'INR', 0, null, true from free_p
union all
select id, 'year', 365, 'INR', 0, null, true from free_p
union all
select id, 'month', 30, 'USD', 0, null, true from free_p
union all
select id, 'year', 365, 'USD', 0, null, true from free_p
union all
select id, 'month', 30, 'INR', 19900, 29900, true from pro_p
union all
select id, 'year', 365, 'INR', 149900, 238800, true from pro_p
union all
select id, 'month', 30, 'USD', 499, 699, true from pro_p
union all
select id, 'year', 365, 'USD', 3999, 5988, true from pro_p
on conflict (plan_id, interval, currency) do nothing;

-- Seed Features (every basic feature is FREE; Pro unlocks expanded/exclusive/cloud capabilities)
with free_p as (select id from public.plans where code = 'free'),
     pro_p as (select id from public.plans where code = 'pro')
insert into public.plan_features (plan_id, feature_key, category, display_label, description, enabled, limit_value, sort_order)
select id, k, cat, lbl, descr, en, lim, ord from free_p, (values
  ('voice.core', 'Core (Always Free)', 'Live Voice & Wake Word', 'Real-time voice conversation, offline Vosk wake word & hands-free mode', true, null::bigint, 1),
  ('chat.basic', 'Core (Always Free)', 'ChatBox & Basic Tools', 'Full ChatBox, markdown responses, writing helpers & file previews', true, null, 2),
  ('phone.control', 'Core (Always Free)', 'Phone Control & Alarms', 'Accessibility control, calling, WhatsApp, Blinkit, Rapido, Clock & Gallery', true, null, 3),
  ('ai.byok', 'Core (Always Free)', 'Unlimited BYOK API Keys', 'Bring your own free or paid API keys (Gemini, Groq, OpenAI, Claude, DeepSeek & presets)', true, null, 4),
  ('ui.core_themes', 'Core (Always Free)', 'Core Themes & 3D Orbs', 'Light, Dark, custom accents & standard animated WebGL orbs', true, null, 5),
  ('ai.byok_rotation', 'AI & Power', 'Multi-Key Auto Rotation', 'Automatic key pool failover & latency-aware routing', false, null, 10),
  ('quota.daily', 'AI & Power', 'Daily Hosted Usage Quota', 'Server-tracked OpenCode, ChatBox & Agents daily request cap', true, 100, 11),
  ('quota.monthly', 'AI & Power', 'Monthly Hosted Usage Quota', 'Server-tracked OpenCode, ChatBox & Agents monthly request cap', true, 500, 12),
  ('agents.team_mode', 'AI & Power', 'Agent Team Mode Runs / Day', 'Multi-agent board with parallel builders, reviewers & judges', true, 2, 13),
  ('voice.all_voices', 'Voice & Persona', 'All 30 Live Call Voices', 'Standard voice selection on Free; full 30-voice catalog on Pro', false, null, 20),
  ('persona.pro_modes', 'Voice & Persona', 'Extended Companion Moods', 'Extra Kyraa / Ultron moods, custom persona slots & diary sync', false, null, 21),
  ('automation.max_rules', 'Automation & Connectors', 'Active Schedules & Rules', 'Scheduled tasks and Automation Studio trigger rules', true, 3, 30),
  ('mcp.max_connectors', 'Automation & Connectors', 'Connected MCP Apps', '81 built-in MCP apps plus custom MCP server connections', true, 5, 31),
  ('creation.pro_templates', 'Creation & Sync', 'Pro Export Templates', 'Watermark-free Pro PPTX, PDF & website generator templates', false, null, 40),
  ('sync.cloud_backup', 'Creation & Sync', 'Cloud Sync & Backup', 'Encrypted sync for Lifetime Skills & Neural Memory across devices', false, 3, 41),
  ('devices.max_paired', 'Creation & Sync', 'Paired Devices', 'Signed-in Android devices sharing your account & hub', true, 1, 42),
  ('ui.pro_cosmetics', 'Cosmetics', 'Exclusive Pro Orbs & 4K Scenes', 'Exclusive WebGL orbs, 4K Daydream scenes & premium launcher icons', false, null, 50),
  ('updates.early_access', 'Perks', 'Early-Access Beta Channel', 'First access to new releases & priority billing support', false, null, 60)
) as v(k, cat, lbl, descr, en, lim, ord)
union all
select id, k, cat, lbl, descr, en, lim, ord from pro_p, (values
  ('voice.core', 'Core (Always Free)', 'Live Voice & Wake Word', 'Real-time voice conversation, offline Vosk wake word & hands-free mode', true, null::bigint, 1),
  ('chat.basic', 'Core (Always Free)', 'ChatBox & Basic Tools', 'Full ChatBox, markdown responses, writing helpers & file previews', true, null, 2),
  ('phone.control', 'Core (Always Free)', 'Phone Control & Alarms', 'Accessibility control, calling, WhatsApp, Blinkit, Rapido, Clock & Gallery', true, null, 3),
  ('ai.byok', 'Core (Always Free)', 'Unlimited BYOK API Keys', 'Bring your own free or paid API keys (Gemini, Groq, OpenAI, Claude, DeepSeek & presets)', true, null, 4),
  ('ui.core_themes', 'Core (Always Free)', 'Core Themes & 3D Orbs', 'Light, Dark, custom accents & standard animated WebGL orbs', true, null, 5),
  ('ai.byok_rotation', 'AI & Power', 'Multi-Key Auto Rotation', 'Automatic key pool failover & latency-aware routing', true, null, 10),
  ('quota.daily', 'AI & Power', 'Daily Hosted Usage Quota', 'Server-tracked OpenCode, ChatBox & Agents daily request cap', true, 1000, 11),
  ('quota.monthly', 'AI & Power', 'Monthly Hosted Usage Quota', 'Server-tracked OpenCode, ChatBox & Agents monthly request cap', true, 10000, 12),
  ('agents.team_mode', 'AI & Power', 'Agent Team Mode Runs / Day', 'Unlimited multi-agent team runs with priority retries', true, 9999, 13),
  ('voice.all_voices', 'Voice & Persona', 'All 30 Live Call Voices', 'Unlock all 30 Live Call voices & fine-tuned voice settings', true, null, 20),
  ('persona.pro_modes', 'Voice & Persona', 'Extended Companion Moods', 'Extra Kyraa / Ultron moods, custom persona slots & diary sync', true, null, 21),
  ('automation.max_rules', 'Automation & Connectors', 'Active Schedules & Rules', 'Unlimited scheduled tasks and Automation Studio rules', true, 9999, 30),
  ('mcp.max_connectors', 'Automation & Connectors', 'Connected MCP Apps', 'Connect all 81+ MCP apps & custom servers without caps', true, 9999, 31),
  ('creation.pro_templates', 'Creation & Sync', 'Pro Export Templates', 'Watermark-free Pro PPTX, PDF & website generator templates', true, null, 40),
  ('sync.cloud_backup', 'Creation & Sync', 'Cloud Sync & Backup', 'Unlimited Lifetime Skills & encrypted cloud backup across devices', true, 9999, 41),
  ('devices.max_paired', 'Creation & Sync', 'Paired Devices', 'Up to 5 paired Android devices sharing your Pro Pass', true, 5, 42),
  ('ui.pro_cosmetics', 'Cosmetics', 'Exclusive Pro Orbs & 4K Scenes', 'All exclusive Pro orbs, 4K Daydream scenes & launcher icon packs', true, null, 50),
  ('updates.early_access', 'Perks', 'Early-Access Beta Channel', 'First access to beta builds & priority support queue', true, null, 60)
) as v(k, cat, lbl, descr, en, lim, ord)
on conflict (plan_id, feature_key) do nothing;

-- Seed Runtime App Config
insert into public.app_config (key, value_json, description)
values
  ('trial_enabled', 'true'::jsonb, 'Allow signed-in users to start a one-time free Pro trial.'),
  ('trial_days', '7'::jsonb, 'Length of the free trial in days.'),
  ('grace_period_hours', '72'::jsonb, 'Offline/renewal grace window for active Pro accounts.'),
  ('checkout_enabled', 'false'::jsonb, 'Flip to true once your chosen free payment gateway is plugged in (Phase 5).'),
  ('free_gateway_mode', '"pending_free_gateway"'::jsonb, 'Active checkout adapter name.'),
  ('announcement_banner', '""'::jsonb, 'Optional top announcement banner text across website.'),
  ('no_refund_policy_text', '"Prepaid Pro passes are non-refundable after activation. Try every Pro feature free with the 7-day trial before purchasing."'::jsonb, 'Shown on checkout & legal pages.')
on conflict (key) do nothing;

-- Seed initial APK release metadata (update URL & SHA-256 from /admin)
insert into public.releases (version_name, version_code, channel, download_url, sha256, size_bytes, min_android_sdk, changelog_md, is_latest)
values (
  '1.8.8',
  144,
  'stable',
  'https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/latest',
  '',
  0,
  26,
  '- Free AI provider presets, API key links & setup guides\n- 30-voice Live Call picker & direct hangup control\n- 81 MCP apps, live registry search & skills\n- Muse-style scheduled tasks & redesigned Updates\n- Ready for JARVIS Pro Prepaid Passes & Activation Keys',
  true
)
on conflict (version_code) do nothing;

-- JARVIS Communication Intelligence Engine (JCIE) core schema.
-- Strictly additive migration: does not alter or drop any existing JARVIS tables.
-- Security model matches existing repo conventions (owner_analytics, udn_core, pro_entitlement_mirror):
--   - Default-deny RLS enabled + forced on every table.
--   - All privileges revoked from anon and authenticated roles.
--   - All client mutations and reads flow through authenticated Supabase Edge Functions
--     (service_role) using security definer RPCs where atomic transitions are required.

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------------
-- 1. Account-level JCIE settings & emergency pause
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_accounts (
    user_id uuid primary key references auth.users(id) on delete cascade,
    automation_paused boolean not null default true,
    pause_reason text not null default 'initial_setup',
    default_reply_delay_ms integer not null default 3500
        check (default_reply_delay_ms >= 0 and default_reply_delay_ms <= 60000),
    autonomous_messaging_authorized boolean not null default false,
    authorized_at timestamptz null,
    retention_days integer not null default 30
        check (retention_days >= 1 and retention_days <= 365),
    updated_at timestamptz not null default now(),
    created_at timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- 2. Connected communication providers (provider-agnostic)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_connectors (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    provider_type text not null
        check (provider_type in ('whatsapp_cloud_api', 'whatsapp_mcp_bridge', 'voip_webrtc')),
    provider_official boolean not null default true,
    display_name text not null default 'WhatsApp MCP',
    status text not null default 'disconnected'
        check (status in ('disconnected', 'connecting', 'pairing_required', 'connected', 'paused', 'error', 'revoked')),
    account_identifier text null,
    webhook_verify_hash text null,
    last_sync_at timestamptz null,
    last_error_code text null,
    last_error_summary text null,
    health_status text not null default 'unknown'
        check (health_status in ('healthy', 'degraded', 'unhealthy', 'unknown')),
    metadata jsonb not null default '{}'::jsonb,
    verified_at timestamptz null,
    revoked_at timestamptz null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (user_id, provider_type)
);

-- ---------------------------------------------------------------------------
-- 3. Server-side encrypted secret & session vault (AES-256-GCM envelope)
--    Plaintext secrets NEVER enter client responses, logs, or Android storage.
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_encrypted_secrets (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    connector_id uuid null references public.jcie_connectors(id) on delete cascade,
    secret_kind text not null
        check (secret_kind in ('whatsapp_cloud_token', 'whatsapp_app_secret', 'whatsapp_webhook_token', 'whatsapp_mcp_bearer', 'whatsapp_session_blob', 'fcm_service_account')),
    ciphertext_b64 text not null,
    iv_b64 text not null,
    auth_tag_b64 text not null,
    key_version integer not null default 1,
    expires_at timestamptz null,
    rotated_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    unique (user_id, connector_id, secret_kind)
);

-- ---------------------------------------------------------------------------
-- 4. Independent multi-device registry & compatibility profiles
--    Complements existing udn_devices and app_devices without replacing them.
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_device_profiles (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    install_id uuid not null,
    udn_device_id uuid null,
    manufacturer text not null default 'unknown',
    brand text not null default 'unknown',
    model text not null default 'unknown',
    device_class text not null default 'phone'
        check (device_class in ('compact_phone', 'phone', 'foldable', 'tablet', 'other')),
    android_release text not null default 'unknown',
    api_level integer not null default 0,
    app_version text not null default 'unknown',
    capabilities jsonb not null default '{}'::jsonb,
    unavailable_reasons jsonb not null default '{}'::jsonb,
    fcm_token text null,
    fcm_updated_at timestamptz null,
    sync_cursor bigint not null default 0,
    revoked_at timestamptz null,
    last_seen_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    unique (user_id, install_id)
);

create index if not exists idx_jcie_device_profiles_user_active
    on public.jcie_device_profiles (user_id, last_seen_at desc)
    where revoked_at is null;

-- ---------------------------------------------------------------------------
-- 5. Per-contact automation policies
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_contact_policies (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    channel text not null default 'whatsapp'
        check (channel in ('whatsapp', 'voip', 'sms_notify')),
    contact_id text not null,
    display_label text not null default '',
    automation_mode text not null default 'human_review'
        check (automation_mode in ('disabled', 'human_review', 'draft_only', 'auto_reply')),
    allow_autonomous_send boolean not null default false,
    reply_delay_ms integer null
        check (reply_delay_ms is null or (reply_delay_ms >= 0 and reply_delay_ms <= 60000)),
    max_replies_per_hour integer not null default 6
        check (max_replies_per_hour >= 0 and max_replies_per_hour <= 60),
    preferred_language text not null default 'auto',
    escalation_keywords jsonb not null default '["otp","password","pin","bank","transfer","payment","urgent","emergency"]'::jsonb,
    notes text not null default '',
    updated_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    unique (user_id, channel, contact_id)
);

-- ---------------------------------------------------------------------------
-- 6. Durable communication event queue & idempotency log
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_events (
    seq bigserial not null,
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    connector_id uuid null references public.jcie_connectors(id) on delete set null,
    channel text not null
        check (channel in ('whatsapp', 'voip', 'sim_state', 'system')),
    direction text not null
        check (direction in ('inbound', 'outbound', 'status', 'internal')),
    external_event_id text not null,
    conversation_id text not null default '',
    contact_id text not null default '',
    event_type text not null default 'message',
    sender_is_self boolean not null default false,
    payload_redacted jsonb not null default '{}'::jsonb,
    status text not null default 'pending'
        check (status in ('pending', 'processing', 'completed', 'skipped', 'escalated', 'retry_scheduled', 'dead_letter')),
    attempts integer not null default 0,
    max_attempts integer not null default 5,
    next_attempt_at timestamptz not null default now(),
    locked_by text null,
    locked_at timestamptz null,
    last_error text null,
    processed_at timestamptz null,
    created_at timestamptz not null default now(),
    unique (user_id, channel, external_event_id)
);

create index if not exists idx_jcie_events_queue
    on public.jcie_events (status, next_attempt_at asc, created_at asc)
    where status in ('pending', 'retry_scheduled');

create index if not exists idx_jcie_events_user_seq
    on public.jcie_events (user_id, seq desc);

-- ---------------------------------------------------------------------------
-- 7. Dead-letter records for permanently failed or unrecoverable events
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_dead_letters (
    id uuid primary key default gen_random_uuid(),
    event_id uuid not null references public.jcie_events(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    channel text not null,
    reason text not null,
    attempts integer not null,
    replayed_at timestamptz null,
    created_at timestamptz not null default now()
);

create index if not exists idx_jcie_dead_letters_user
    on public.jcie_dead_letters (user_id, created_at desc);

-- ---------------------------------------------------------------------------
-- 8. Auditable action & security log (metadata only — no raw secret values)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_audit_logs (
    id bigserial primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    connector_id uuid null references public.jcie_connectors(id) on delete set null,
    device_install_id uuid null,
    actor_type text not null default 'system'
        check (actor_type in ('user', 'owner', 'worker', 'webhook', 'mcp', 'system')),
    action text not null,
    outcome text not null
        check (outcome in ('ok', 'denied', 'skipped', 'escalated', 'error')),
    severity text not null default 'info'
        check (severity in ('info', 'warning', 'error', 'security')),
    summary text not null default '',
    details jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default now()
);

create index if not exists idx_jcie_audit_logs_user_created
    on public.jcie_audit_logs (user_id, created_at desc);

create index if not exists idx_jcie_audit_logs_severity
    on public.jcie_audit_logs (severity, created_at desc);

-- ---------------------------------------------------------------------------
-- 9. Call records & summaries (VoIP & permitted SIM call-state events)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_call_records (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    device_install_id uuid null,
    call_kind text not null
        check (call_kind in ('voip_gemini_live', 'voip_webrtc', 'sim_state_only')),
    direction text not null
        check (direction in ('inbound', 'outbound')),
    remote_party_label text not null default '',
    consent_disclosed boolean not null default false,
    human_takeover boolean not null default false,
    duration_seconds integer not null default 0 check (duration_seconds >= 0),
    status text not null default 'ended'
        check (status in ('ringing', 'active', 'human_takeover', 'ended', 'missed', 'declined', 'failed')),
    summary_text text not null default '',
    failure_reason text null,
    started_at timestamptz not null default now(),
    ended_at timestamptz null,
    created_at timestamptz not null default now()
);

create index if not exists idx_jcie_call_records_user_created
    on public.jcie_call_records (user_id, created_at desc);

-- ---------------------------------------------------------------------------
-- 10. Cloud worker heartbeats (monitored by Owner Dashboard)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_worker_heartbeats (
    worker_id text primary key,
    role text not null default 'communication_worker',
    status text not null default 'healthy'
        check (status in ('healthy', 'degraded', 'paused', 'unhealthy')),
    version text not null default '1.0.0',
    active_sessions integer not null default 0,
    queue_lag_ms bigint not null default 0,
    last_event_at timestamptz null,
    metadata jsonb not null default '{}'::jsonb,
    last_heartbeat_at timestamptz not null default now(),
    started_at timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- 11. Lightweight fixed-window rate limits for JCIE API endpoints
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_rate_limits (
    bucket_key text primary key,
    window_start timestamptz not null default now(),
    hit_count integer not null default 1
);

-- ---------------------------------------------------------------------------
-- Default-deny RLS across all JCIE tables
-- ---------------------------------------------------------------------------
alter table public.jcie_accounts enable row level security;
alter table public.jcie_accounts force row level security;
alter table public.jcie_connectors enable row level security;
alter table public.jcie_connectors force row level security;
alter table public.jcie_encrypted_secrets enable row level security;
alter table public.jcie_encrypted_secrets force row level security;
alter table public.jcie_device_profiles enable row level security;
alter table public.jcie_device_profiles force row level security;
alter table public.jcie_contact_policies enable row level security;
alter table public.jcie_contact_policies force row level security;
alter table public.jcie_events enable row level security;
alter table public.jcie_events force row level security;
alter table public.jcie_dead_letters enable row level security;
alter table public.jcie_dead_letters force row level security;
alter table public.jcie_audit_logs enable row level security;
alter table public.jcie_audit_logs force row level security;
alter table public.jcie_call_records enable row level security;
alter table public.jcie_call_records force row level security;
alter table public.jcie_worker_heartbeats enable row level security;
alter table public.jcie_worker_heartbeats force row level security;
alter table public.jcie_rate_limits enable row level security;
alter table public.jcie_rate_limits force row level security;

revoke all on table public.jcie_accounts from anon, authenticated;
revoke all on table public.jcie_connectors from anon, authenticated;
revoke all on table public.jcie_encrypted_secrets from anon, authenticated;
revoke all on table public.jcie_device_profiles from anon, authenticated;
revoke all on table public.jcie_contact_policies from anon, authenticated;
revoke all on table public.jcie_events from anon, authenticated;
revoke all on table public.jcie_dead_letters from anon, authenticated;
revoke all on table public.jcie_audit_logs from anon, authenticated;
revoke all on table public.jcie_call_records from anon, authenticated;
revoke all on table public.jcie_worker_heartbeats from anon, authenticated;
revoke all on table public.jcie_rate_limits from anon, authenticated;

grant select, insert, update, delete on table public.jcie_accounts to service_role;
grant select, insert, update, delete on table public.jcie_connectors to service_role;
grant select, insert, update, delete on table public.jcie_encrypted_secrets to service_role;
grant select, insert, update, delete on table public.jcie_device_profiles to service_role;
grant select, insert, update, delete on table public.jcie_contact_policies to service_role;
grant select, insert, update, delete on table public.jcie_events to service_role;
grant select, insert, update, delete on table public.jcie_dead_letters to service_role;
grant select, insert, update, delete on table public.jcie_audit_logs to service_role;
grant select, insert, update, delete on table public.jcie_call_records to service_role;
grant select, insert, update, delete on table public.jcie_worker_heartbeats to service_role;
grant select, insert, update, delete on table public.jcie_rate_limits to service_role;

-- ---------------------------------------------------------------------------
-- Security-definer atomic RPCs (service_role only)
-- ---------------------------------------------------------------------------

create or replace function public.jcie_rate_check(
    p_bucket text,
    p_limit integer,
    p_window_seconds integer
) returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_now timestamptz := now();
    v_count integer;
begin
    insert into public.jcie_rate_limits (bucket_key, window_start, hit_count)
    values (p_bucket, v_now, 1)
    on conflict (bucket_key) do update
    set
        hit_count = case
            when public.jcie_rate_limits.window_start + make_interval(secs => p_window_seconds) <= v_now
                then 1
            else public.jcie_rate_limits.hit_count + 1
        end,
        window_start = case
            when public.jcie_rate_limits.window_start + make_interval(secs => p_window_seconds) <= v_now
                then v_now
            else public.jcie_rate_limits.window_start
        end
    returning hit_count into v_count;

    return v_count <= p_limit;
end;
$$;

create or replace function public.jcie_enqueue_event(
    p_user_id uuid,
    p_connector_id uuid,
    p_channel text,
    p_direction text,
    p_external_event_id text,
    p_conversation_id text,
    p_contact_id text,
    p_event_type text,
    p_sender_is_self boolean,
    p_payload_redacted jsonb,
    p_delay_ms integer default 0
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_id uuid;
    v_seq bigint;
    v_inserted boolean := false;
begin
    insert into public.jcie_events (
        user_id, connector_id, channel, direction, external_event_id,
        conversation_id, contact_id, event_type, sender_is_self,
        payload_redacted, status, next_attempt_at
    ) values (
        p_user_id, p_connector_id, p_channel, p_direction, p_external_event_id,
        coalesce(p_conversation_id, ''), coalesce(p_contact_id, ''),
        coalesce(p_event_type, 'message'), coalesce(p_sender_is_self, false),
        coalesce(p_payload_redacted, '{}'::jsonb), 'pending',
        now() + make_interval(secs => greatest(0, least(p_delay_ms, 60000)) / 1000.0)
    )
    on conflict (user_id, channel, external_event_id) do nothing
    returning id, seq into v_id, v_seq;

    if v_id is not null then
        v_inserted := true;
    else
        select id, seq into v_id, v_seq
        from public.jcie_events
        where user_id = p_user_id
          and channel = p_channel
          and external_event_id = p_external_event_id;
    end if;

    return jsonb_build_object(
        'event_id', v_id,
        'seq', v_seq,
        'deduplicated', not v_inserted
    );
end;
$$;

create or replace function public.jcie_claim_events(
    p_worker_id text,
    p_limit integer default 10
) returns setof public.jcie_events
language plpgsql
security definer
set search_path = public
as $$
begin
    return query
    with candidate as (
        select id
        from public.jcie_events
        where status in ('pending', 'retry_scheduled')
          and next_attempt_at <= now()
        order by next_attempt_at asc, created_at asc
        limit greatest(1, least(p_limit, 50))
        for update skip locked
    )
    update public.jcie_events e
    set
        status = 'processing',
        attempts = e.attempts + 1,
        locked_by = p_worker_id,
        locked_at = now()
    from candidate c
    where e.id = c.id
    returning e.*;
end;
$$;

create or replace function public.jcie_complete_event(
    p_event_id uuid,
    p_status text default 'completed',
    p_note text default null
) returns void
language plpgsql
security definer
set search_path = public
as $$
begin
    if p_status not in ('completed', 'skipped', 'escalated') then
        raise exception 'Invalid completion status: %', p_status;
    end if;

    update public.jcie_events
    set
        status = p_status,
        locked_by = null,
        locked_at = null,
        last_error = left(coalesce(p_note, ''), 500),
        processed_at = now()
    where id = p_event_id;
end;
$$;

create or replace function public.jcie_fail_event(
    p_event_id uuid,
    p_error text
) returns text
language plpgsql
security definer
set search_path = public
as $$
declare
    v_ev public.jcie_events%rowtype;
    v_backoff_sec integer;
begin
    select * into v_ev from public.jcie_events where id = p_event_id for update;
    if not found then
        return 'missing';
    end if;

    if v_ev.attempts >= v_ev.max_attempts then
        update public.jcie_events
        set
            status = 'dead_letter',
            locked_by = null,
            locked_at = null,
            last_error = left(coalesce(p_error, 'unknown_error'), 500)
        where id = p_event_id;

        insert into public.jcie_dead_letters (event_id, user_id, channel, reason, attempts)
        values (v_ev.id, v_ev.user_id, v_ev.channel, left(coalesce(p_error, 'unknown_error'), 500), v_ev.attempts);

        return 'dead_letter';
    end if;

    v_backoff_sec := least(3600, (power(2, v_ev.attempts) * 5)::integer);

    update public.jcie_events
    set
        status = 'retry_scheduled',
        locked_by = null,
        locked_at = null,
        last_error = left(coalesce(p_error, 'unknown_error'), 500),
        next_attempt_at = now() + make_interval(secs => v_backoff_sec)
    where id = p_event_id;

    return 'retry_scheduled';
end;
$$;

create or replace function public.jcie_replay_dead_letter(
    p_user_id uuid,
    p_dead_letter_id uuid
) returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_event_id uuid;
begin
    update public.jcie_dead_letters
    set replayed_at = now()
    where id = p_dead_letter_id
      and user_id = p_user_id
      and replayed_at is null
    returning event_id into v_event_id;

    if v_event_id is null then
        return false;
    end if;

    update public.jcie_events
    set
        status = 'pending',
        attempts = 0,
        next_attempt_at = now(),
        locked_by = null,
        locked_at = null,
        last_error = null
    where id = v_event_id
      and user_id = p_user_id;

    return true;
end;
$$;

create or replace function public.jcie_dashboard_summary()
returns jsonb
language sql
security definer
set search_path = public
as $$
    select jsonb_build_object(
        'workers', coalesce((
            select jsonb_agg(jsonb_build_object(
                'worker_id', w.worker_id,
                'role', w.role,
                'status', case
                    when w.last_heartbeat_at < now() - interval '3 minutes' then 'unhealthy'
                    else w.status
                end,
                'version', w.version,
                'active_sessions', w.active_sessions,
                'queue_lag_ms', w.queue_lag_ms,
                'last_event_at', w.last_event_at,
                'last_heartbeat_at', w.last_heartbeat_at
            ) order by w.last_heartbeat_at desc)
            from (select * from public.jcie_worker_heartbeats order by last_heartbeat_at desc limit 20) w
        ), '[]'::jsonb),
        'connectors', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', c.id,
                'user_id', c.user_id,
                'provider_type', c.provider_type,
                'provider_official', c.provider_official,
                'display_name', c.display_name,
                'status', c.status,
                'health_status', c.health_status,
                'account_identifier', c.account_identifier,
                'last_sync_at', c.last_sync_at,
                'last_error_code', c.last_error_code,
                'last_error_summary', c.last_error_summary,
                'verified_at', c.verified_at
            ) order by c.updated_at desc)
            from (select * from public.jcie_connectors order by updated_at desc limit 50) c
        ), '[]'::jsonb),
        'queue', jsonb_build_object(
            'pending', (select count(*) from public.jcie_events where status = 'pending'),
            'processing', (select count(*) from public.jcie_events where status = 'processing'),
            'retry_scheduled', (select count(*) from public.jcie_events where status = 'retry_scheduled'),
            'completed_24h', (select count(*) from public.jcie_events where status = 'completed' and processed_at >= now() - interval '24 hours'),
            'escalated_24h', (select count(*) from public.jcie_events where status = 'escalated' and processed_at >= now() - interval '24 hours'),
            'dead_letter', (select count(*) from public.jcie_dead_letters where replayed_at is null),
            'last_processed_at', (select max(processed_at) from public.jcie_events where status in ('completed', 'skipped', 'escalated'))
        ),
        'accounts', jsonb_build_object(
            'total', (select count(*) from public.jcie_accounts),
            'paused', (select count(*) from public.jcie_accounts where automation_paused = true),
            'autonomous_authorized', (select count(*) from public.jcie_accounts where autonomous_messaging_authorized = true)
        ),
        'devices', jsonb_build_object(
            'total_active', (select count(*) from public.jcie_device_profiles where revoked_at is null),
            'fcm_registered', (select count(*) from public.jcie_device_profiles where revoked_at is null and fcm_token is not null),
            'by_manufacturer', coalesce((
                select jsonb_agg(jsonb_build_object('label', manufacturer, 'count', cnt) order by cnt desc)
                from (
                    select manufacturer, count(*)::int as cnt
                    from public.jcie_device_profiles
                    where revoked_at is null
                    group by manufacturer
                    order by cnt desc
                    limit 12
                ) m
            ), '[]'::jsonb)
        ),
        'contact_policies_count', (select count(*) from public.jcie_contact_policies),
        'recent_actions', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', a.id,
                'user_id', a.user_id,
                'actor_type', a.actor_type,
                'action', a.action,
                'outcome', a.outcome,
                'severity', a.severity,
                'summary', a.summary,
                'created_at', a.created_at
            ) order by a.created_at desc)
            from (select * from public.jcie_audit_logs order by created_at desc limit 30) a
        ), '[]'::jsonb),
        'security_logs', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', a.id,
                'user_id', a.user_id,
                'action', a.action,
                'outcome', a.outcome,
                'severity', a.severity,
                'summary', a.summary,
                'created_at', a.created_at
            ) order by a.created_at desc)
            from (
                select * from public.jcie_audit_logs
                where severity in ('warning', 'error', 'security')
                order by created_at desc
                limit 25
            ) a
        ), '[]'::jsonb)
    );
$$;

create or replace function public.jcie_purge_expired()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_events_deleted integer := 0;
    v_audit_deleted integer := 0;
    v_rates_deleted integer := 0;
begin
    delete from public.jcie_events e
    using public.jcie_accounts a
    where e.user_id = a.user_id
      and e.status in ('completed', 'skipped', 'escalated')
      and e.processed_at < now() - make_interval(days => a.retention_days);
    get diagnostics v_events_deleted = row_count;

    delete from public.jcie_audit_logs l
    where l.created_at < now() - interval '90 days';
    get diagnostics v_audit_deleted = row_count;

    delete from public.jcie_rate_limits
    where window_start < now() - interval '24 hours';
    get diagnostics v_rates_deleted = row_count;

    return jsonb_build_object(
        'events_deleted', v_events_deleted,
        'audit_deleted', v_audit_deleted,
        'rate_limits_deleted', v_rates_deleted
    );
end;
$$;

revoke all on function public.jcie_rate_check(text, integer, integer) from public, anon, authenticated;
revoke all on function public.jcie_enqueue_event(uuid, uuid, text, text, text, text, text, text, boolean, jsonb, integer) from public, anon, authenticated;
revoke all on function public.jcie_claim_events(text, integer) from public, anon, authenticated;
revoke all on function public.jcie_complete_event(uuid, text, text) from public, anon, authenticated;
revoke all on function public.jcie_fail_event(uuid, text) from public, anon, authenticated;
revoke all on function public.jcie_replay_dead_letter(uuid, uuid) from public, anon, authenticated;
revoke all on function public.jcie_dashboard_summary() from public, anon, authenticated;
revoke all on function public.jcie_purge_expired() from public, anon, authenticated;

grant execute on function public.jcie_rate_check(text, integer, integer) to service_role;
grant execute on function public.jcie_enqueue_event(uuid, uuid, text, text, text, text, text, text, boolean, jsonb, integer) to service_role;
grant execute on function public.jcie_claim_events(text, integer) to service_role;
grant execute on function public.jcie_complete_event(uuid, text, text) to service_role;
grant execute on function public.jcie_fail_event(uuid, text) to service_role;
grant execute on function public.jcie_replay_dead_letter(uuid, uuid) to service_role;
grant execute on function public.jcie_dashboard_summary() to service_role;
grant execute on function public.jcie_purge_expired() to service_role;

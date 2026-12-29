-- JARVIS Communication Intelligence Engine (JCIE) core schema.
-- Primary WhatsApp backend: open-source edouard-claude/whatsapp-mcp v0.2.0 (MIT License,
-- Rust wa-mcp + Go wa-bridge on whatsmeow MPL-2.0). Meta Cloud API is NOT required.
--
-- Strictly additive migration: does not alter or drop any existing JARVIS tables.
-- Security model matches existing repo conventions (owner_analytics, udn_core, pro_entitlement_mirror):
--   - Default-deny RLS enabled + forced on every table.
--   - All privileges revoked from PUBLIC, anon, and authenticated roles.
--   - All reads/writes flow through authenticated Edge Functions (service_role)
--     or the per-user authenticated cloud worker.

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
-- 2. Connected communication providers (edouard-claude/whatsapp-mcp primary)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_connectors (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    provider_type text not null
        check (provider_type in ('edouard_whatsapp_mcp_termux', 'whatsapp_mcp_bridge', 'voip_webrtc')),
    provider_official boolean not null default false,
    display_name text not null default 'WhatsApp MCP',
    status text not null default 'disconnected'
        check (status in ('disconnected', 'pairing', 'connecting', 'connected', 'reconnecting', 'paused', 'session_expired', 'error', 'revoked')),
    account_identifier text null,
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

-- Prevent two active users from claiming the same bridge host/identifier.
create unique index if not exists idx_jcie_connectors_active_account_id
    on public.jcie_connectors (provider_type, account_identifier)
    where status <> 'revoked' and account_identifier is not null;

-- ---------------------------------------------------------------------------
-- 3. Per-user hashed MCP bearer tokens (eliminates shared cross-tenant token IDOR)
--    Plaintext tokens (jmcp_...) are returned ONCE on creation and never stored.
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_mcp_tokens (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    token_hash text not null unique,
    label text not null default 'Android Chatbox MCP',
    expires_at timestamptz not null default (now() + interval '90 days'),
    last_used_at timestamptz null,
    revoked_at timestamptz null,
    created_at timestamptz not null default now()
);

create index if not exists idx_jcie_mcp_tokens_user_active
    on public.jcie_mcp_tokens (user_id)
    where revoked_at is null;

-- ---------------------------------------------------------------------------
-- 4. Server-side encrypted secret & session vault (AES-256-GCM + AAD envelope)
--    Plaintext secrets NEVER enter client responses, logs, or Android storage.
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_encrypted_secrets (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    connector_id uuid null references public.jcie_connectors(id) on delete cascade,
    secret_kind text not null
        check (secret_kind in ('whatsapp_mcp_bearer', 'whatsapp_bridge_hmac', 'whatsapp_session_blob', 'voip_turn_credential')),
    ciphertext_b64 text not null,
    iv_b64 text not null,
    auth_tag_b64 text not null,
    key_version integer not null default 1 check (key_version >= 1),
    expires_at timestamptz null,
    rotated_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    unique nulls not distinct (user_id, connector_id, secret_kind)
);

-- ---------------------------------------------------------------------------
-- 5. Independent multi-device registry & compatibility profiles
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
-- 6. Per-contact automation policies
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
    escalation_keywords jsonb not null default '["otp","password","passcode","pin","cvv","bank","transfer","payment","upi","urgent","emergency","ओटीपी","पासवर्ड","पैसे"]'::jsonb,
    notes text not null default '',
    updated_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    unique (user_id, channel, contact_id)
);

-- ---------------------------------------------------------------------------
-- 7. Durable communication event queue & idempotency log
--    Transient inbound text is stored only in `transient_payload` while pending/processing
--    and scrubbed automatically upon completion, escalation, skip, or dead-lettering.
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
    outbound_idempotency_key text null,
    outbound_sent_at timestamptz null,
    conversation_id text not null default '',
    contact_id text not null default '',
    event_type text not null default 'message',
    sender_is_self boolean not null default false,
    payload_metadata jsonb not null default '{}'::jsonb,
    transient_payload jsonb null,
    status text not null default 'pending'
        check (status in ('pending', 'processing', 'completed', 'skipped', 'escalated', 'retry_scheduled', 'dead_letter')),
    attempts integer not null default 0,
    max_attempts integer not null default 5,
    next_attempt_at timestamptz not null default now(),
    locked_by text null,
    locked_at timestamptz null,
    note text not null default '',
    last_error text null,
    processed_at timestamptz null,
    created_at timestamptz not null default now(),
    unique (user_id, channel, external_event_id)
);

create unique index if not exists idx_jcie_events_outbound_idemp
    on public.jcie_events (outbound_idempotency_key)
    where outbound_idempotency_key is not null;

create index if not exists idx_jcie_events_queue
    on public.jcie_events (status, next_attempt_at asc, created_at asc)
    where status in ('pending', 'retry_scheduled', 'processing');

create index if not exists idx_jcie_events_user_seq
    on public.jcie_events (user_id, seq desc);

-- ---------------------------------------------------------------------------
-- 8. Dead-letter records (one active row per failed event)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_dead_letters (
    id uuid primary key default gen_random_uuid(),
    event_id uuid not null unique references public.jcie_events(id) on delete cascade,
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
-- 9. Auditable action & security log (metadata only — no raw message bodies/secrets)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_audit_logs (
    id bigserial primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    connector_id uuid null references public.jcie_connectors(id) on delete set null,
    device_install_id uuid null,
    actor_type text not null default 'system'
        check (actor_type in ('user', 'owner', 'worker', 'bridge', 'mcp', 'system')),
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
-- 10. Call records & summaries (VoIP, Gemini Live, & permitted SIM call-state)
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
-- 11. Cloud worker heartbeats (Owner Dashboard only)
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_worker_heartbeats (
    worker_id text primary key,
    role text not null default 'communication_worker',
    status text not null default 'healthy'
        check (status in ('healthy', 'degraded', 'paused', 'unhealthy')),
    version text not null default '2.0.0',
    active_sessions integer not null default 0,
    queue_lag_ms bigint not null default 0,
    last_event_at timestamptz null,
    metadata jsonb not null default '{}'::jsonb,
    last_heartbeat_at timestamptz not null default now(),
    started_at timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- 12. Fixed-window rate limits for JCIE API endpoints
-- ---------------------------------------------------------------------------
create table if not exists public.jcie_rate_limits (
    bucket_key text primary key,
    window_start timestamptz not null default now(),
    hit_count integer not null default 1
);

-- ---------------------------------------------------------------------------
-- Default-deny RLS across all JCIE tables
-- ---------------------------------------------------------------------------
do $$
declare
    t text;
begin
    foreach t in array array[
        'jcie_accounts',
        'jcie_connectors',
        'jcie_mcp_tokens',
        'jcie_encrypted_secrets',
        'jcie_device_profiles',
        'jcie_contact_policies',
        'jcie_events',
        'jcie_dead_letters',
        'jcie_audit_logs',
        'jcie_call_records',
        'jcie_worker_heartbeats',
        'jcie_rate_limits'
    ] loop
        execute format('alter table public.%I enable row level security', t);
        execute format('alter table public.%I force row level security', t);
        execute format('revoke all on table public.%I from public, anon, authenticated', t);
        execute format('grant select, insert, update, delete on table public.%I to service_role', t);
    end loop;
end $$;

grant usage, select on sequence public.jcie_events_seq_seq to service_role;
grant usage, select on sequence public.jcie_audit_logs_id_seq to service_role;
revoke all on sequence public.jcie_events_seq_seq from public, anon, authenticated;
revoke all on sequence public.jcie_audit_logs_id_seq from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- Security-definer atomic RPCs (service_role only, pinned search_path)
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
    v_window integer := greatest(1, least(coalesce(p_window_seconds, 60), 86400));
    v_count integer;
begin
    if coalesce(p_limit, 0) <= 0 then
        return false;
    end if;

    insert into public.jcie_rate_limits (bucket_key, window_start, hit_count)
    values (p_bucket, v_now, 1)
    on conflict (bucket_key) do update
    set
        hit_count = case
            when public.jcie_rate_limits.window_start + make_interval(secs => v_window) <= v_now
                then 1
            else public.jcie_rate_limits.hit_count + 1
        end,
        window_start = case
            when public.jcie_rate_limits.window_start + make_interval(secs => v_window) <= v_now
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
    p_payload_metadata jsonb,
    p_transient_payload jsonb default null,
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
    v_delay integer := greatest(0, least(coalesce(p_delay_ms, 0), 60000));
begin
    insert into public.jcie_events (
        user_id, connector_id, channel, direction, external_event_id,
        conversation_id, contact_id, event_type, sender_is_self,
        payload_metadata, transient_payload, status, next_attempt_at
    ) values (
        p_user_id, p_connector_id, p_channel, p_direction, p_external_event_id,
        coalesce(p_conversation_id, ''), coalesce(p_contact_id, ''),
        coalesce(p_event_type, 'message'), coalesce(p_sender_is_self, false),
        coalesce(p_payload_metadata, '{}'::jsonb), p_transient_payload, 'pending',
        now() + make_interval(secs => v_delay / 1000.0)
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

-- Atomic claim with stale-lock recovery: rows stuck in `processing` > 5 minutes are reclaimed.
create or replace function public.jcie_claim_events(
    p_worker_id text,
    p_limit integer default 10,
    p_stale_lock_seconds integer default 300
) returns setof public.jcie_events
language plpgsql
security definer
set search_path = public
as $$
declare
    v_stale interval := make_interval(secs => greatest(30, least(coalesce(p_stale_lock_seconds, 300), 3600)));
begin
    return query
    with candidate as (
        select id
        from public.jcie_events
        where (
            (status in ('pending', 'retry_scheduled') and next_attempt_at <= now())
            or (status = 'processing' and locked_at < now() - v_stale)
        )
        and attempts < max_attempts
        order by next_attempt_at asc, created_at asc
        limit greatest(1, least(coalesce(p_limit, 10), 50))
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

-- Records outbound idempotency claim before sending to prevent duplicate WhatsApp messages on retry.
create or replace function public.jcie_mark_outbound_sending(
    p_event_id uuid,
    p_worker_id text,
    p_idempotency_key text
) returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_rows integer := 0;
begin
    update public.jcie_events
    set outbound_idempotency_key = p_idempotency_key
    where id = p_event_id
      and status = 'processing'
      and locked_by = p_worker_id
      and outbound_idempotency_key is null
      and outbound_sent_at is null;
    get diagnostics v_rows = row_count;
    return v_rows = 1;
exception
    when unique_violation then
        return false;
end;
$$;

create or replace function public.jcie_mark_outbound_sent(
    p_event_id uuid,
    p_worker_id text
) returns void
language plpgsql
security definer
set search_path = public
as $$
begin
    update public.jcie_events
    set outbound_sent_at = now()
    where id = p_event_id
      and locked_by = p_worker_id;
end;
$$;

-- Completes event and scrubs transient plaintext payload immediately.
create or replace function public.jcie_complete_event(
    p_event_id uuid,
    p_worker_id text,
    p_status text default 'completed',
    p_note text default null
) returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_rows integer := 0;
begin
    if p_status not in ('completed', 'skipped', 'escalated') then
        raise exception 'Invalid completion status: %', p_status;
    end if;

    update public.jcie_events
    set
        status = p_status,
        locked_by = null,
        locked_at = null,
        note = left(coalesce(p_note, ''), 300),
        last_error = null,
        transient_payload = null,
        processed_at = now()
    where id = p_event_id
      and status = 'processing'
      and (p_worker_id is null or locked_by = p_worker_id);

    get diagnostics v_rows = row_count;
    return v_rows = 1;
end;
$$;

-- Retries with overflow-safe exponential backoff or dead-letters once (scrubs transient plaintext).
create or replace function public.jcie_fail_event(
    p_event_id uuid,
    p_worker_id text,
    p_error text,
    p_permanent boolean default false
) returns text
language plpgsql
security definer
set search_path = public
as $$
declare
    v_ev public.jcie_events%rowtype;
    v_backoff_sec integer;
    v_safe_err text := left(coalesce(p_error, 'unknown_error'), 500);
begin
    select * into v_ev
    from public.jcie_events
    where id = p_event_id
      and status = 'processing'
      and (p_worker_id is null or locked_by = p_worker_id)
    for update;

    if not found then
        return 'not_locked';
    end if;

    if p_permanent or v_ev.attempts >= v_ev.max_attempts then
        update public.jcie_events
        set
            status = 'dead_letter',
            locked_by = null,
            locked_at = null,
            last_error = v_safe_err,
            transient_payload = null,
            processed_at = now()
        where id = p_event_id;

        insert into public.jcie_dead_letters (event_id, user_id, channel, reason, attempts)
        values (v_ev.id, v_ev.user_id, v_ev.channel, v_safe_err, v_ev.attempts)
        on conflict (event_id) do update
        set reason = excluded.reason, attempts = excluded.attempts, replayed_at = null;

        return 'dead_letter';
    end if;

    v_backoff_sec := least(3600, (power(2, least(v_ev.attempts, 10)) * 5)::integer);

    update public.jcie_events
    set
        status = 'retry_scheduled',
        locked_by = null,
        locked_at = null,
        last_error = v_safe_err,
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
      and created_at >= now() - interval '7 days'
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
        last_error = null,
        processed_at = null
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
        'active_mcp_tokens_count', (select count(*) from public.jcie_mcp_tokens where revoked_at is null and expires_at > now()),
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
    v_dead_deleted integer := 0;
    v_calls_deleted integer := 0;
    v_tokens_deleted integer := 0;
    v_audit_deleted integer := 0;
    v_rates_deleted integer := 0;
begin
    delete from public.jcie_events e
    where e.status in ('completed', 'skipped', 'escalated')
      and e.processed_at < now() - make_interval(
          days => coalesce((select a.retention_days from public.jcie_accounts a where a.user_id = e.user_id), 30)
      );
    get diagnostics v_events_deleted = row_count;

    delete from public.jcie_dead_letters
    where created_at < now() - interval '30 days';
    get diagnostics v_dead_deleted = row_count;

    delete from public.jcie_call_records
    where created_at < now() - interval '90 days';
    get diagnostics v_calls_deleted = row_count;

    delete from public.jcie_mcp_tokens
    where expires_at < now() - interval '7 days'
       or (revoked_at is not null and revoked_at < now() - interval '7 days');
    get diagnostics v_tokens_deleted = row_count;

    delete from public.jcie_audit_logs
    where created_at < now() - interval '90 days';
    get diagnostics v_audit_deleted = row_count;

    delete from public.jcie_rate_limits
    where window_start < now() - interval '24 hours';
    get diagnostics v_rates_deleted = row_count;

    return jsonb_build_object(
        'events_deleted', v_events_deleted,
        'dead_letters_deleted', v_dead_deleted,
        'calls_deleted', v_calls_deleted,
        'tokens_deleted', v_tokens_deleted,
        'audit_deleted', v_audit_deleted,
        'rate_limits_deleted', v_rates_deleted
    );
end;
$$;

revoke all on function public.jcie_rate_check(text, integer, integer) from public, anon, authenticated;
revoke all on function public.jcie_enqueue_event(uuid, uuid, text, text, text, text, text, text, boolean, jsonb, jsonb, integer) from public, anon, authenticated;
revoke all on function public.jcie_claim_events(text, integer, integer) from public, anon, authenticated;
revoke all on function public.jcie_mark_outbound_sending(uuid, text, text) from public, anon, authenticated;
revoke all on function public.jcie_mark_outbound_sent(uuid, text) from public, anon, authenticated;
revoke all on function public.jcie_complete_event(uuid, text, text, text) from public, anon, authenticated;
revoke all on function public.jcie_fail_event(uuid, text, text, boolean) from public, anon, authenticated;
revoke all on function public.jcie_replay_dead_letter(uuid, uuid) from public, anon, authenticated;
revoke all on function public.jcie_dashboard_summary() from public, anon, authenticated;
revoke all on function public.jcie_purge_expired() from public, anon, authenticated;

grant execute on function public.jcie_rate_check(text, integer, integer) to service_role;
grant execute on function public.jcie_enqueue_event(uuid, uuid, text, text, text, text, text, text, boolean, jsonb, jsonb, integer) to service_role;
grant execute on function public.jcie_claim_events(text, integer, integer) to service_role;
grant execute on function public.jcie_mark_outbound_sending(uuid, text, text) to service_role;
grant execute on function public.jcie_mark_outbound_sent(uuid, text) to service_role;
grant execute on function public.jcie_complete_event(uuid, text, text, text) to service_role;
grant execute on function public.jcie_fail_event(uuid, text, text, boolean) to service_role;
grant execute on function public.jcie_replay_dead_letter(uuid, uuid) to service_role;
grant execute on function public.jcie_dashboard_summary() to service_role;
grant execute on function public.jcie_purge_expired() to service_role;

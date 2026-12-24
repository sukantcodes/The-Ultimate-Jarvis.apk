-- Per-user OpenCode & Chatbox usage limits with strict RLS, zero-initialized new accounts,
-- idempotent request accounting, and row-level locking for concurrent safety.
-- Backward-compatible: never resets or overwrites existing users' usage records.

create table if not exists public.user_usage_limits (
  user_id uuid primary key references auth.users(id) on delete cascade,
  requests_used bigint not null default 0 check (requests_used >= 0),
  daily_requests_used bigint not null default 0 check (daily_requests_used >= 0),
  tokens_input bigint not null default 0 check (tokens_input >= 0),
  tokens_output bigint not null default 0 check (tokens_output >= 0),
  daily_limit bigint not null default 100 check (daily_limit >= 0),
  monthly_limit bigint not null default 500 check (monthly_limit >= 0),
  daily_reset_at timestamptz not null default (date_trunc('day', now() at time zone 'utc') + interval '1 day'),
  monthly_reset_at timestamptz not null default (date_trunc('month', now() at time zone 'utc') + interval '1 month'),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.user_usage_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  request_id text not null check (char_length(request_id) between 4 and 128),
  source text not null default 'chatbox' check (source in ('chatbox', 'workspace', 'agents')),
  model_id text not null default '' check (char_length(model_id) <= 160),
  tokens_input bigint not null default 0 check (tokens_input >= 0),
  tokens_output bigint not null default 0 check (tokens_output >= 0),
  created_at timestamptz not null default now(),
  unique (user_id, request_id)
);

create index if not exists idx_user_usage_events_user_created
  on public.user_usage_events (user_id, created_at desc);

alter table public.user_usage_limits enable row level security;
alter table public.user_usage_events enable row level security;

revoke all on public.user_usage_limits from public, anon, authenticated;
revoke all on public.user_usage_events from public, anon, authenticated;

grant select on public.user_usage_limits to authenticated;
grant select on public.user_usage_events to authenticated;

drop policy if exists user_usage_limits_select_own on public.user_usage_limits;
create policy user_usage_limits_select_own
  on public.user_usage_limits
  for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists user_usage_events_select_own on public.user_usage_events;
create policy user_usage_events_select_own
  on public.user_usage_events
  for select
  to authenticated
  using (auth.uid() = user_id);

-- Idempotent initialization helper (service_role only). Never resets existing records.
create or replace function public.usage_init_user(p_user_id uuid)
returns public.user_usage_limits
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.user_usage_limits;
  v_now timestamptz := now() at time zone 'utc';
begin
  insert into public.user_usage_limits (user_id, daily_reset_at, monthly_reset_at)
  values (
    p_user_id,
    date_trunc('day', v_now) + interval '1 day',
    date_trunc('month', v_now) + interval '1 month'
  )
  on conflict (user_id) do nothing;

  select * into v_row
  from public.user_usage_limits
  where user_id = p_user_id;

  return v_row;
end;
$$;

-- Trigger so every newly registered auth.users row starts at ZERO automatically.
create or replace function public.handle_new_user_usage()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  perform public.usage_init_user(new.id);
  return new;
end;
$$;

drop trigger if exists on_auth_user_created_usage on auth.users;
create trigger on_auth_user_created_usage
  after insert on auth.users
  for each row
  execute function public.handle_new_user_usage();

-- Safe backfill for existing users (does NOT modify or reset any existing row).
insert into public.user_usage_limits (user_id)
select id from auth.users
on conflict (user_id) do nothing;

-- Atomic, idempotent, concurrency-safe request accounting and quota enforcement.
-- Prevents double counting via UNIQUE (user_id, request_id) and row locking (FOR UPDATE).
create or replace function public.usage_record_request(
  p_user_id uuid,
  p_request_id text,
  p_source text default 'chatbox',
  p_model_id text default '',
  p_tokens_in bigint default 0,
  p_tokens_out bigint default 0,
  p_enforce_limit boolean default true
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.user_usage_limits;
  v_now timestamptz := now() at time zone 'utc';
  v_inserted_id uuid;
  v_source text := case when p_source in ('chatbox', 'workspace', 'agents') then p_source else 'chatbox' end;
  v_in bigint := greatest(0, least(coalesce(p_tokens_in, 0), 10000000));
  v_out bigint := greatest(0, least(coalesce(p_tokens_out, 0), 10000000));
begin
  -- Guarantee row exists starting at ZERO without resetting existing usage.
  insert into public.user_usage_limits (user_id, daily_reset_at, monthly_reset_at)
  values (
    p_user_id,
    date_trunc('day', v_now) + interval '1 day',
    date_trunc('month', v_now) + interval '1 month'
  )
  on conflict (user_id) do nothing;

  select * into v_row
  from public.user_usage_limits
  where user_id = p_user_id
  for update;

  -- Roll over expired windows atomically.
  if v_row.daily_reset_at <= v_now then
    v_row.daily_requests_used := 0;
    v_row.daily_reset_at := date_trunc('day', v_now) + interval '1 day';
  end if;
  if v_row.monthly_reset_at <= v_now then
    v_row.requests_used := 0;
    v_row.tokens_input := 0;
    v_row.tokens_output := 0;
    v_row.monthly_reset_at := date_trunc('month', v_now) + interval '1 month';
  end if;

  -- Idempotency check: same (user_id, request_id) must never double-count.
  if exists (
    select 1 from public.user_usage_events
    where user_id = p_user_id and request_id = p_request_id
  ) then
    return jsonb_build_object(
      'allowed', true,
      'duplicate', true,
      'requests_used', v_row.requests_used,
      'daily_requests_used', v_row.daily_requests_used,
      'tokens_input', v_row.tokens_input,
      'tokens_output', v_row.tokens_output,
      'daily_limit', v_row.daily_limit,
      'monthly_limit', v_row.monthly_limit,
      'remaining_daily', greatest(0, v_row.daily_limit - v_row.daily_requests_used),
      'remaining_monthly', greatest(0, v_row.monthly_limit - v_row.requests_used),
      'daily_reset_at', v_row.daily_reset_at,
      'monthly_reset_at', v_row.monthly_reset_at
    );
  end if;

  -- Enforce quota server-side before mutating counters.
  if p_enforce_limit and (v_row.daily_requests_used >= v_row.daily_limit or v_row.requests_used >= v_row.monthly_limit) then
    update public.user_usage_limits
    set daily_requests_used = v_row.daily_requests_used,
        requests_used = v_row.requests_used,
        tokens_input = v_row.tokens_input,
        tokens_output = v_row.tokens_output,
        daily_reset_at = v_row.daily_reset_at,
        monthly_reset_at = v_row.monthly_reset_at,
        updated_at = now()
    where user_id = p_user_id;

    return jsonb_build_object(
      'allowed', false,
      'duplicate', false,
      'reason', case when v_row.daily_requests_used >= v_row.daily_limit then 'daily_limit_exceeded' else 'monthly_limit_exceeded' end,
      'requests_used', v_row.requests_used,
      'daily_requests_used', v_row.daily_requests_used,
      'tokens_input', v_row.tokens_input,
      'tokens_output', v_row.tokens_output,
      'daily_limit', v_row.daily_limit,
      'monthly_limit', v_row.monthly_limit,
      'remaining_daily', greatest(0, v_row.daily_limit - v_row.daily_requests_used),
      'remaining_monthly', greatest(0, v_row.monthly_limit - v_row.requests_used),
      'daily_reset_at', v_row.daily_reset_at,
      'monthly_reset_at', v_row.monthly_reset_at
    );
  end if;

  insert into public.user_usage_events (user_id, request_id, source, model_id, tokens_input, tokens_output)
  values (p_user_id, p_request_id, v_source, left(coalesce(p_model_id, ''), 160), v_in, v_out)
  on conflict (user_id, request_id) do nothing
  returning id into v_inserted_id;

  if v_inserted_id is not null then
    v_row.daily_requests_used := v_row.daily_requests_used + 1;
    v_row.requests_used := v_row.requests_used + 1;
    v_row.tokens_input := v_row.tokens_input + v_in;
    v_row.tokens_output := v_row.tokens_output + v_out;
  end if;

  update public.user_usage_limits
  set daily_requests_used = v_row.daily_requests_used,
      requests_used = v_row.requests_used,
      tokens_input = v_row.tokens_input,
      tokens_output = v_row.tokens_output,
      daily_reset_at = v_row.daily_reset_at,
      monthly_reset_at = v_row.monthly_reset_at,
      updated_at = now()
  where user_id = p_user_id;

  return jsonb_build_object(
    'allowed', true,
    'duplicate', v_inserted_id is null,
    'requests_used', v_row.requests_used,
    'daily_requests_used', v_row.daily_requests_used,
    'tokens_input', v_row.tokens_input,
    'tokens_output', v_row.tokens_output,
    'daily_limit', v_row.daily_limit,
    'monthly_limit', v_row.monthly_limit,
    'remaining_daily', greatest(0, v_row.daily_limit - v_row.daily_requests_used),
    'remaining_monthly', greatest(0, v_row.monthly_limit - v_row.requests_used),
    'daily_reset_at', v_row.daily_reset_at,
    'monthly_reset_at', v_row.monthly_reset_at
  );
end;
$$;

revoke all on function public.usage_init_user(uuid) from public, anon, authenticated;
revoke all on function public.handle_new_user_usage() from public, anon, authenticated;
revoke all on function public.usage_record_request(uuid, text, text, text, bigint, bigint, boolean) from public, anon, authenticated;

grant execute on function public.usage_init_user(uuid) to service_role;
grant execute on function public.usage_record_request(uuid, text, text, text, bigint, bigint, boolean) to service_role;

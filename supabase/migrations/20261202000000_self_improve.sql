-- JARVIS self-improvement: proposals the owner has discussed, their audit trail and the safety limits.
-- Additive only. Nothing existing is altered. Row Level Security is on with NO policies, so the app (anon /
-- authenticated roles) can never read or write these tables directly; only the `self-improve` Edge Function
-- (service role) can, after it has checked that the caller is the owner.

create table if not exists public.self_improve_proposals (
  id             uuid primary key default gen_random_uuid(),
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  created_by     uuid not null,
  title          text not null check (char_length(title) between 5 and 120),
  problem        text not null check (char_length(problem) between 20 and 2000),
  plan           text not null check (char_length(plan) between 20 and 4000),
  risk           text not null check (risk in ('low', 'medium', 'high')),
  files_hint     text[] not null default '{}' check (cardinality(files_hint) <= 8),
  status         text not null default 'draft'
                 check (status in ('draft', 'approved', 'running', 'pr_open', 'merged', 'published', 'failed', 'rejected')),
  approved_at    timestamptz,
  run_id         text check (run_id is null or run_id ~ '^[0-9]{1,20}$'),
  run_url        text check (run_url is null or run_url like 'https://github.com/%'),
  pr_url         text check (pr_url is null or pr_url like 'https://github.com/%'),
  branch         text check (branch is null or branch like 'jarvis-auto/%'),
  commit_sha     text check (commit_sha is null or commit_sha ~ '^[0-9a-f]{7,40}$'),
  version_name   text check (version_name is null or char_length(version_name) <= 40),
  result_summary text check (result_summary is null or char_length(result_summary) <= 1500)
);

create index if not exists self_improve_proposals_status_idx  on public.self_improve_proposals (status, updated_at desc);
create index if not exists self_improve_proposals_created_idx on public.self_improve_proposals (created_at desc);
-- At most one improvement can be approved or running at any moment, enforced by the database itself.
create unique index if not exists self_improve_one_active_idx
  on public.self_improve_proposals ((true)) where status in ('approved', 'running');

create table if not exists public.self_improve_events (
  id          bigint generated always as identity primary key,
  at          timestamptz not null default now(),
  proposal_id uuid references public.self_improve_proposals (id) on delete cascade,
  actor       text not null check (actor in ('owner', 'pipeline', 'system', 'jarvis')),
  kind        text not null check (char_length(kind) <= 60),
  detail      text not null default '' check (char_length(detail) <= 500)
);
create index if not exists self_improve_events_proposal_idx on public.self_improve_events (proposal_id, at desc);

-- One row. The owner can change these with plain SQL; the function reads them on every request.
create table if not exists public.self_improve_settings (
  id                   boolean primary key default true check (id),
  max_runs_per_day     integer not null default 2  check (max_runs_per_day between 1 and 20),
  max_open_drafts      integer not null default 5  check (max_open_drafts between 1 and 50),
  max_drafts_per_day   integer not null default 10 check (max_drafts_per_day between 1 and 100),
  pause_after_failures integer not null default 3  check (pause_after_failures between 1 and 20),
  stale_minutes        integer not null default 90 check (stale_minutes between 10 and 600),
  resume_at            timestamptz
);
insert into public.self_improve_settings (id) values (true) on conflict (id) do nothing;

alter table public.self_improve_proposals enable row level security;
alter table public.self_improve_events    enable row level security;
alter table public.self_improve_settings  enable row level security;

revoke all on public.self_improve_proposals from anon, authenticated;
revoke all on public.self_improve_events    from anon, authenticated;
revoke all on public.self_improve_settings  from anon, authenticated;

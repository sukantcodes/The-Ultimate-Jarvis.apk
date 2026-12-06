-- Lifetime skill library: skills the owner installs in Jarvis (website, document and other) are kept for life in the signed-in Google account.
create table if not exists public.jarvis_lifetime_skills (
  user_id uuid not null references auth.users(id) on delete cascade default auth.uid(),
  skill_id text not null,
  kind text not null check (kind in ('website', 'document', 'other')),
  name text not null,
  description text not null default '',
  body text not null default '',
  source text not null default '',
  enabled boolean not null default true,
  deleted boolean not null default false,
  created_at_ms bigint not null default 0,
  updated_at_ms bigint not null default 0,
  primary key (user_id, skill_id)
);

alter table public.jarvis_lifetime_skills enable row level security;

create policy "own skills select" on public.jarvis_lifetime_skills for select using (auth.uid() = user_id);
create policy "own skills insert" on public.jarvis_lifetime_skills for insert with check (auth.uid() = user_id);
create policy "own skills update" on public.jarvis_lifetime_skills for update using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "own skills delete" on public.jarvis_lifetime_skills for delete using (auth.uid() = user_id);

create index if not exists jarvis_lifetime_skills_updated on public.jarvis_lifetime_skills (user_id, updated_at_ms desc);

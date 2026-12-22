-- Personal Skill Library with attached reference files and per-user Row Level Security.
create table if not exists public.jarvis_skill_library (
  user_id uuid not null references auth.users(id) on delete cascade default auth.uid(),
  skill_id text not null,
  name text not null,
  description text not null default '',
  instruction_file_name text not null default 'SKILL.md',
  instructions_text text not null default '',
  references_json text not null default '[]',
  enabled boolean not null default true,
  deleted boolean not null default false,
  created_at_ms bigint not null default 0,
  updated_at_ms bigint not null default 0,
  primary key (user_id, skill_id)
);

alter table public.jarvis_skill_library enable row level security;

create policy "skill library select own"
  on public.jarvis_skill_library for select
  using (auth.uid() = user_id);

create policy "skill library insert own"
  on public.jarvis_skill_library for insert
  with check (auth.uid() = user_id);

create policy "skill library update own"
  on public.jarvis_skill_library for update
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

create policy "skill library delete own"
  on public.jarvis_skill_library for delete
  using (auth.uid() = user_id);

create index if not exists jarvis_skill_library_updated
  on public.jarvis_skill_library (user_id, updated_at_ms desc);

insert into storage.buckets (id, name, public)
values ('jarvis-skill-refs', 'jarvis-skill-refs', false)
on conflict (id) do nothing;

create policy "skill refs select own"
  on storage.objects for select
  using (bucket_id = 'jarvis-skill-refs' and auth.uid()::text = (storage.foldername(name))[1]);

create policy "skill refs insert own"
  on storage.objects for insert
  with check (bucket_id = 'jarvis-skill-refs' and auth.uid()::text = (storage.foldername(name))[1]);

create policy "skill refs update own"
  on storage.objects for update
  using (bucket_id = 'jarvis-skill-refs' and auth.uid()::text = (storage.foldername(name))[1]);

create policy "skill refs delete own"
  on storage.objects for delete
  using (bucket_id = 'jarvis-skill-refs' and auth.uid()::text = (storage.foldername(name))[1]);

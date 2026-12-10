-- Website-only content, media, support and privacy-minimized analytics.
-- Additive migration: does not alter Android auth, OTA, app analytics or owner-dashboard tables.

create extension if not exists pgcrypto;

create table if not exists public.website_admins (
  user_id uuid primary key references auth.users(id) on delete cascade,
  role text not null default 'owner' check (role in ('owner','editor','support')),
  created_at timestamptz not null default now()
);

create or replace function public.is_website_admin(required_roles text[] default array['owner','editor','support'])
returns boolean language sql stable security definer set search_path = public, auth, pg_temp
as $$ select exists(select 1 from public.website_admins where user_id = auth.uid() and role = any(required_roles)) $$;

create table if not exists public.website_pages (
  id uuid primary key default gen_random_uuid(),
  slug text not null unique check (slug ~ '^/?[a-z0-9/-]*$'),
  title text not null check (char_length(title) between 1 and 120),
  meta_description text not null default '' check (char_length(meta_description) <= 320),
  og_image_path text,
  canonical_url text,
  indexing text not null default 'index' check (indexing in ('index','noindex')),
  status text not null default 'draft' check (status in ('draft','published','archived')),
  published_at timestamptz,
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users(id)
);

create table if not exists public.website_sections (
  id uuid primary key default gen_random_uuid(),
  page_id uuid not null references public.website_pages(id) on delete cascade,
  section_key text not null check (section_key ~ '^[a-z0-9_-]{1,80}$'),
  content jsonb not null default '{}'::jsonb check (jsonb_typeof(content) = 'object'),
  sort_order integer not null default 0 check (sort_order between 0 and 1000),
  status text not null default 'draft' check (status in ('draft','published','archived')),
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users(id),
  unique(page_id, section_key)
);
create index if not exists website_sections_page_sort_idx on public.website_sections(page_id, sort_order);

create table if not exists public.website_media (
  id uuid primary key default gen_random_uuid(),
  storage_path text not null unique check (storage_path !~ '\.\.'),
  file_name text not null check (char_length(file_name) between 1 and 180),
  mime_type text not null check (mime_type in ('image/jpeg','image/png','image/webp','image/avif','image/svg+xml','video/mp4','video/webm')),
  size_bytes bigint not null check (size_bytes between 1 and 52428800),
  alt_text text not null default '' check (char_length(alt_text) <= 300),
  folder text not null default 'general' check (folder ~ '^[a-z0-9/_-]{1,120}$'),
  created_at timestamptz not null default now(),
  created_by uuid not null references auth.users(id)
);

create table if not exists public.website_announcements (
  id uuid primary key default gen_random_uuid(),
  message text not null check (char_length(message) between 1 and 240),
  link_url text,
  starts_at timestamptz,
  ends_at timestamptz,
  is_active boolean not null default false,
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users(id),
  check (ends_at is null or starts_at is null or ends_at > starts_at)
);

create table if not exists public.website_faqs (
  id uuid primary key default gen_random_uuid(),
  question text not null check (char_length(question) between 3 and 240),
  answer text not null check (char_length(answer) between 3 and 4000),
  category text not null default 'general' check (category ~ '^[a-z0-9_-]{1,60}$'),
  sort_order integer not null default 0,
  status text not null default 'draft' check (status in ('draft','published','archived')),
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users(id)
);
create index if not exists website_faqs_public_idx on public.website_faqs(status, category, sort_order);

create table if not exists public.website_support_requests (
  id uuid primary key default gen_random_uuid(),
  ticket_number bigint generated always as identity unique,
  category text not null check (category in ('installation','account','voice','ai','study','automation','bug','privacy','other')),
  email text not null check (char_length(email) between 3 and 254),
  subject text not null check (char_length(subject) between 3 and 160),
  description text not null check (char_length(description) between 20 and 5000),
  app_version text check (app_version is null or char_length(app_version) <= 40),
  android_version text check (android_version is null or char_length(android_version) <= 40),
  status text not null default 'new' check (status in ('new','in_progress','waiting','resolved','closed')),
  internal_notes text not null default '' check (char_length(internal_notes) <= 10000),
  tracking_token_hash text not null unique,
  ip_hash text,
  user_agent text check (user_agent is null or char_length(user_agent) <= 500),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  assigned_to uuid references auth.users(id)
);
create index if not exists website_support_status_created_idx on public.website_support_requests(status, created_at desc);
create index if not exists website_support_email_idx on public.website_support_requests(lower(email));

create table if not exists public.website_analytics_events (
  id bigint generated always as identity primary key,
  event_name text not null check (event_name in ('page_view','download_click','support_submit','outbound_github')),
  path text not null check (path ~ '^/[A-Za-z0-9_./-]{0,240}$'),
  referrer_host text check (referrer_host is null or char_length(referrer_host) <= 180),
  session_hash text check (session_hash is null or char_length(session_hash) = 64),
  created_at timestamptz not null default now()
);
create index if not exists website_analytics_event_created_idx on public.website_analytics_events(event_name, created_at desc);
create index if not exists website_analytics_path_created_idx on public.website_analytics_events(path, created_at desc);

create table if not exists public.website_settings (
  key text primary key check (key ~ '^[a-z0-9_.-]{1,100}$'),
  value jsonb not null default '{}'::jsonb,
  is_public boolean not null default false,
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users(id)
);

create table if not exists public.website_admin_audit_logs (
  id bigint generated always as identity primary key,
  admin_id uuid not null references auth.users(id),
  action text not null check (char_length(action) between 2 and 100),
  entity_type text not null check (char_length(entity_type) between 2 and 80),
  entity_id text,
  changes jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);
create index if not exists website_audit_admin_created_idx on public.website_admin_audit_logs(admin_id, created_at desc);

alter table public.website_admins enable row level security;
alter table public.website_pages enable row level security;
alter table public.website_sections enable row level security;
alter table public.website_media enable row level security;
alter table public.website_announcements enable row level security;
alter table public.website_faqs enable row level security;
alter table public.website_support_requests enable row level security;
alter table public.website_analytics_events enable row level security;
alter table public.website_settings enable row level security;
alter table public.website_admin_audit_logs enable row level security;

create policy website_pages_public_read on public.website_pages for select to anon, authenticated using (status = 'published');
create policy website_sections_public_read on public.website_sections for select to anon, authenticated using (status = 'published' and exists(select 1 from public.website_pages p where p.id = page_id and p.status = 'published'));
create policy website_faqs_public_read on public.website_faqs for select to anon, authenticated using (status = 'published');
create policy website_announcements_public_read on public.website_announcements for select to anon, authenticated using (is_active and (starts_at is null or starts_at <= now()) and (ends_at is null or ends_at >= now()));
create policy website_settings_public_read on public.website_settings for select to anon, authenticated using (is_public);

create policy website_admins_self_read on public.website_admins for select to authenticated using (user_id = auth.uid());
create policy website_pages_admin_all on public.website_pages for all to authenticated using (public.is_website_admin(array['owner','editor'])) with check (public.is_website_admin(array['owner','editor']));
create policy website_sections_admin_all on public.website_sections for all to authenticated using (public.is_website_admin(array['owner','editor'])) with check (public.is_website_admin(array['owner','editor']));
create policy website_media_admin_all on public.website_media for all to authenticated using (public.is_website_admin(array['owner','editor'])) with check (public.is_website_admin(array['owner','editor']));
create policy website_announcements_admin_all on public.website_announcements for all to authenticated using (public.is_website_admin(array['owner','editor'])) with check (public.is_website_admin(array['owner','editor']));
create policy website_faqs_admin_all on public.website_faqs for all to authenticated using (public.is_website_admin(array['owner','editor'])) with check (public.is_website_admin(array['owner','editor']));
create policy website_support_admin_all on public.website_support_requests for all to authenticated using (public.is_website_admin(array['owner','support'])) with check (public.is_website_admin(array['owner','support']));
create policy website_analytics_admin_read on public.website_analytics_events for select to authenticated using (public.is_website_admin(array['owner','editor']));
create policy website_settings_admin_all on public.website_settings for all to authenticated using (public.is_website_admin(array['owner'])) with check (public.is_website_admin(array['owner']));
create policy website_audit_admin_read on public.website_admin_audit_logs for select to authenticated using (public.is_website_admin(array['owner']));

-- Browser clients cannot create support or analytics records directly. Route handlers validate, rate-limit and use service_role.
revoke insert, update, delete on public.website_support_requests, public.website_analytics_events from anon, authenticated;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('website-media', 'website-media', true, 52428800, array['image/jpeg','image/png','image/webp','image/avif','image/svg+xml','video/mp4','video/webm'])
on conflict (id) do update set file_size_limit = excluded.file_size_limit, allowed_mime_types = excluded.allowed_mime_types;

create policy website_media_public_storage_read on storage.objects for select to public using (bucket_id = 'website-media');
create policy website_media_admin_storage_insert on storage.objects for insert to authenticated with check (bucket_id = 'website-media' and public.is_website_admin(array['owner','editor']));
create policy website_media_admin_storage_update on storage.objects for update to authenticated using (bucket_id = 'website-media' and public.is_website_admin(array['owner','editor'])) with check (bucket_id = 'website-media' and public.is_website_admin(array['owner','editor']));
create policy website_media_admin_storage_delete on storage.objects for delete to authenticated using (bucket_id = 'website-media' and public.is_website_admin(array['owner','editor']));

revoke all on function public.is_website_admin(text[]) from public;
grant execute on function public.is_website_admin(text[]) to anon, authenticated, service_role;

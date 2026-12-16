-- JARVIS WorkSpace Independent OTA Metadata Schema
-- Target Supabase project: "Jarvis WorkSpace OTA" (ref: iytmispszoiueaxqbtrg)
--
-- APK binaries are NEVER stored in Supabase Storage; they live in GitHub Releases (workspace-v*).
-- This database stores release metadata, variant/ABI assets, compatibility constraints, release history,
-- publication status, and channel metadata with strict Row Level Security (RLS).

create extension if not exists pgcrypto;

-- 1. Release channels (`stable`, `beta`)
create table if not exists public.workspace_channels (
  channel     text primary key check (channel in ('stable', 'beta')),
  is_enabled  boolean not null default true,
  description text not null default '' check (char_length(description) <= 240),
  created_at  timestamptz not null default now()
);

insert into public.workspace_channels (channel, is_enabled, description)
values
  ('stable', true, 'Production releases of JARVIS WorkSpace (ai.jarrvis)'),
  ('beta', true, 'Pre-release testing channel for JARVIS WorkSpace (ai.jarrvis)')
on conflict (channel) do nothing;

-- 2. Published and historical releases for ai.jarrvis
create table if not exists public.workspace_releases (
  id                         uuid primary key default gen_random_uuid(),
  channel                    text not null references public.workspace_channels (channel),
  package_name               text not null default 'ai.jarrvis' check (package_name = 'ai.jarrvis'),
  version_code               integer not null check (version_code > 0 and version_code <= 2100000000),
  version_name               text not null check (version_name ~ '^[0-9]+\.[0-9]+\.[0-9]+(-beta\.[1-9][0-9]*)?$' and char_length(version_name) <= 40),
  tag                        text not null check (tag = ('workspace-v' || version_name) and tag ~ '^workspace-v[A-Za-z0-9._-]+$'),
  min_sdk                    integer not null default 24 check (min_sdk between 24 and 99),
  target_sdk                 integer not null default 28 check (target_sdk between 24 and 99),
  min_supported_version_code integer not null default 1 check (min_supported_version_code >= 1 and min_supported_version_code <= version_code),
  is_mandatory               boolean not null default false,
  release_notes              text not null default '' check (char_length(release_notes) <= 16000),
  status                     text not null default 'published' check (status in ('draft', 'published', 'revoked')),
  commit_sha                 text not null check (commit_sha ~ '^[0-9a-f]{40}$'),
  run_id                     bigint check (run_id is null or run_id > 0),
  run_url                    text check (run_url is null or run_url ~ '^https://github\.com/'),
  published_by               text not null default 'github-actions' check (char_length(published_by) <= 120),
  published_at               timestamptz not null default now(),
  updated_at                 timestamptz not null default now(),
  unique (version_code),
  unique (tag),
  check ((channel = 'beta' and version_name like '%-beta.%') or (channel = 'stable' and version_name not like '%-beta.%'))
);

create index if not exists workspace_releases_published_code_idx
  on public.workspace_releases (channel, version_code desc)
  where status = 'published';

create index if not exists workspace_releases_all_published_idx
  on public.workspace_releases (version_code desc)
  where status = 'published';

-- 3. Per-variant APK assets (default arm64 '', '-chroot', '-x86_64')
create table if not exists public.workspace_release_assets (
  id             uuid primary key default gen_random_uuid(),
  release_id     uuid not null references public.workspace_releases (id) on delete cascade,
  variant_suffix text not null check (variant_suffix in ('', '-chroot', '-x86_64')),
  abi            text not null check (abi in ('arm64', 'x86_64')),
  has_chroot     boolean not null default false,
  asset_name     text not null check (asset_name ~ '^JARVIS-WorkSpace-v[A-Za-z0-9._-]+(-chroot|-x86_64)?\.apk$'),
  apk_url        text not null
                 check (apk_url ~* '^https://github\.com/sukantcodes/The-Ultimate-Jarvis\.apk/releases/download/workspace-v[A-Za-z0-9._-]+/[A-Za-z0-9._-]+\.apk$'),
  size_bytes     bigint not null check (size_bytes between 1 and 400000000),
  sha256         text not null check (sha256 ~ '^[A-F0-9]{64}$'),
  cert_sha256    text not null check (cert_sha256 ~ '^[A-F0-9]{64}$'),
  min_sdk        integer not null default 24 check (min_sdk between 24 and 99),
  created_at     timestamptz not null default now(),
  unique (release_id, variant_suffix),
  check (
    (variant_suffix = '' and abi = 'arm64' and has_chroot = false) or
    (variant_suffix = '-chroot' and abi = 'arm64' and has_chroot = true) or
    (variant_suffix = '-x86_64' and abi = 'x86_64' and has_chroot = true)
  )
);

create index if not exists workspace_release_assets_release_idx
  on public.workspace_release_assets (release_id, variant_suffix);

-- 4. Track updated_at automatically on release row updates
create or replace function public.workspace_touch_updated_at()
returns trigger
language plpgsql
set search_path = public, pg_temp
as $$
begin
  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_workspace_releases_touch on public.workspace_releases;
create trigger trg_workspace_releases_touch
  before update on public.workspace_releases
  for each row execute function public.workspace_touch_updated_at();

-- 5. Strict Row Level Security
alter table public.workspace_channels enable row level security;
alter table public.workspace_channels force row level security;
alter table public.workspace_releases enable row level security;
alter table public.workspace_releases force row level security;
alter table public.workspace_release_assets enable row level security;
alter table public.workspace_release_assets force row level security;

revoke all on public.workspace_channels from public, anon, authenticated;
revoke all on public.workspace_releases from public, anon, authenticated;
revoke all on public.workspace_release_assets from public, anon, authenticated;

grant select on public.workspace_channels to anon, authenticated;
grant select on public.workspace_releases to anon, authenticated;
grant select on public.workspace_release_assets to anon, authenticated;

grant select, insert, update on public.workspace_channels to service_role;
grant select, insert, update on public.workspace_releases to service_role;
grant select, insert, update on public.workspace_release_assets to service_role;

drop policy if exists workspace_channels_public_read on public.workspace_channels;
create policy workspace_channels_public_read
  on public.workspace_channels
  for select
  to anon, authenticated
  using (is_enabled = true);

drop policy if exists workspace_releases_public_read on public.workspace_releases;
create policy workspace_releases_public_read
  on public.workspace_releases
  for select
  to anon, authenticated
  using (status = 'published');

drop policy if exists workspace_release_assets_public_read on public.workspace_release_assets;
create policy workspace_release_assets_public_read
  on public.workspace_release_assets
  for select
  to anon, authenticated
  using (
    exists (
      select 1 from public.workspace_releases r
      where r.id = release_id and r.status = 'published'
    )
  );

-- 6. Privileged RPCs (service_role only; never executable by anon/authenticated)
create or replace function public.workspace_ota_publish_release(
  p_channel text,
  p_version_code integer,
  p_version_name text,
  p_tag text,
  p_variant_suffix text,
  p_abi text,
  p_has_chroot boolean,
  p_asset_name text,
  p_apk_url text,
  p_size_bytes bigint,
  p_sha256 text,
  p_cert_sha256 text,
  p_min_sdk integer,
  p_target_sdk integer,
  p_min_supported_version_code integer,
  p_is_mandatory boolean,
  p_release_notes text,
  p_commit_sha text,
  p_run_id bigint,
  p_run_url text,
  p_published_by text default 'github-actions'
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_release public.workspace_releases;
  v_asset   public.workspace_release_assets;
begin
  if not exists (
    select 1 from public.workspace_channels where channel = p_channel and is_enabled = true
  ) then
    raise exception 'channel_not_enabled';
  end if;

  -- Check if this release tag already exists (allowing multi-variant assets like -chroot / -x86_64
  -- to attach to the exact same version_code + commit_sha release).
  select * into v_release
  from public.workspace_releases
  where tag = p_tag
  for update;

  if found then
    if v_release.version_code <> p_version_code
       or v_release.version_name <> p_version_name
       or v_release.channel <> p_channel
       or v_release.commit_sha <> lower(p_commit_sha) then
      raise exception 'release_tag_conflict';
    end if;
    if v_release.status = 'revoked' then
      raise exception 'release_was_revoked';
    end if;
    update public.workspace_releases
    set min_sdk = least(min_sdk, p_min_sdk),
        target_sdk = greatest(target_sdk, p_target_sdk),
        is_mandatory = is_mandatory or coalesce(p_is_mandatory, false),
        release_notes = case when length(coalesce(p_release_notes, '')) > 0 then p_release_notes else release_notes end,
        status = 'published'
    where id = v_release.id
    returning * into v_release;
  else
    -- Strictly monotonic version_code across published WorkSpace releases.
    if exists (
      select 1 from public.workspace_releases
      where status = 'published' and version_code >= p_version_code
    ) then
      raise exception 'release_version_must_increase';
    end if;

    insert into public.workspace_releases (
      channel, package_name, version_code, version_name, tag,
      min_sdk, target_sdk, min_supported_version_code, is_mandatory,
      release_notes, status, commit_sha, run_id, run_url, published_by
    ) values (
      p_channel, 'ai.jarrvis', p_version_code, p_version_name, p_tag,
      p_min_sdk, p_target_sdk, p_min_supported_version_code, coalesce(p_is_mandatory, false),
      coalesce(p_release_notes, ''), 'published', lower(p_commit_sha), p_run_id, p_run_url,
      left(coalesce(nullif(p_published_by, ''), 'github-actions'), 120)
    )
    returning * into v_release;
  end if;

  insert into public.workspace_release_assets (
    release_id, variant_suffix, abi, has_chroot, asset_name,
    apk_url, size_bytes, sha256, cert_sha256, min_sdk
  ) values (
    v_release.id, p_variant_suffix, p_abi, p_has_chroot, p_asset_name,
    p_apk_url, p_size_bytes, upper(p_sha256), upper(p_cert_sha256), p_min_sdk
  )
  on conflict (release_id, variant_suffix) do update
    set abi = excluded.abi,
        has_chroot = excluded.has_chroot,
        asset_name = excluded.asset_name,
        apk_url = excluded.apk_url,
        size_bytes = excluded.size_bytes,
        sha256 = excluded.sha256,
        cert_sha256 = excluded.cert_sha256,
        min_sdk = excluded.min_sdk
  returning * into v_asset;

  return jsonb_build_object(
    'release_id', v_release.id,
    'tag', v_release.tag,
    'channel', v_release.channel,
    'version_code', v_release.version_code,
    'version_name', v_release.version_name,
    'variant_suffix', v_asset.variant_suffix,
    'asset_name', v_asset.asset_name
  );
end;
$$;

create or replace function public.workspace_ota_revoke_release(p_tag text)
returns public.workspace_releases
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_row public.workspace_releases;
begin
  update public.workspace_releases
  set status = 'revoked'
  where tag = p_tag
  returning * into v_row;

  if not found then
    raise exception 'release_not_found';
  end if;
  return v_row;
end;
$$;

revoke all on function public.workspace_touch_updated_at() from public, anon, authenticated;
revoke all on function public.workspace_ota_publish_release(
  text, integer, text, text, text, text, boolean, text, text, bigint, text, text, integer, integer, integer, boolean, text, text, bigint, text, text
) from public, anon, authenticated;
revoke all on function public.workspace_ota_revoke_release(text) from public, anon, authenticated;

grant execute on function public.workspace_ota_publish_release(
  text, integer, text, text, text, text, boolean, text, text, bigint, text, text, integer, integer, integer, boolean, text, text, bigint, text, text
) to service_role;
grant execute on function public.workspace_ota_revoke_release(text) to service_role;

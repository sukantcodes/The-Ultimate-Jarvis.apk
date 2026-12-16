-- Registers the `Antigravity` release branch as enabled without changing the default branch
-- or disabling any other registered branch.
-- Idempotent: safe to re-run or combine with `ota-branch-admin.yml`.

insert into public.ota_branches (branch, is_default, is_enabled, derived_from, description, registered_by)
values (
  'Antigravity',
  false,
  true,
  'main',
  'Antigravity integration branch (JARVIS + JARVIS WorkSpace)',
  'migration'
)
on conflict (branch) do update
  set is_enabled = true,
      description = excluded.description
  where public.ota_branches.is_default = false;

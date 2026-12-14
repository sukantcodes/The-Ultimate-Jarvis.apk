-- Registers the `Jarvis-WorkSpace` release branch alongside `Antigravity` without changing the default branch.
-- Idempotent: safe to re-run or combine with `ota-branch-admin.yml`.

insert into public.ota_branches (branch, is_default, is_enabled, derived_from, description, registered_by)
values (
  'Jarvis-WorkSpace',
  false,
  true,
  'Antigravity',
  'Dual JARVIS + JARVIS WorkSpace release branch',
  'migration'
)
on conflict (branch) do update
  set is_enabled = true,
      description = excluded.description
  where public.ota_branches.is_default = false;

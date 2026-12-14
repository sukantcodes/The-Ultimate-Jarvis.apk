# Dual OTA & Path-Based CI/CD Architecture (`Jarvis-WorkSpace`)

## 1. Application Separation Guarantee

`JARVIS` (`com.jarvis.assistant`) and `JARVIS WorkSpace` (`ai.jarrvis`) live on the shared branch `Jarvis-WorkSpace` while remaining 100% independent Android applications:

| Concern | JARVIS (`com.jarvis.assistant`) | JARVIS WorkSpace (`ai.jarrvis`) |
|---|---|---|
| Source root | Root (`app/`, `build.gradle.kts`) | `workspace/` (`workspace/app/`, `workspace/build.gradle.kts`) |
| Package / App ID | `com.jarvis.assistant` | `ai.jarrvis` |
| Signing identity | Existing `JARVIS_RELEASE_*` keystore (`76:3F:...:D4`) | Dedicated `WORKSPACE_RELEASE_*` keystore (never shared with JARVIS) |
| Release tags | `ota-<branch-slug>-<version_code>` | `workspace-v<version_name>` + `workspace-manifest.json` |
| OTA discovery | Supabase Edge Function (`ota-updates`) + GitHub Releases | GitHub Releases API (`workspace-v*`) + strict `workspace-manifest.json` |
| CI workflow | `.github/workflows/build.yml` | `.github/workflows/workspace-ci.yml` |
| Runtime coupling | Optional launcher & installer entry only | Zero dependency on JARVIS; functions with JARVIS closed/uninstalled |

Cross-app security invariants:
- `WorkSpaceOtaVerifier` rejects any APK whose package name is not `ai.jarrvis` (`com.jarvis.assistant` APKs are refused), checks exact file size + SHA-256, checks `versionCode > installed.versionCode`, verifies `minSdk`, and requires matching signing certificate digests before invoking Android's user-confirmed `PackageInstaller` flow.
- `AppUpdateManager` inside `workspace/` enforces the exact inverse rules against `workspace-v*` releases for self-updates.
- Neither updater suppresses Android's user confirmation prompt or unknown-sources consent flow.

---

## 2. Path-Based CI/CD Routing (Scenarios A, B, C, D)

Path classification is handled by [`scripts/ci/affected_apps.py`](../scripts/ci/affected_apps.py) and tested by [`scripts/ci/test_affected_apps.py`](../scripts/ci/test_affected_apps.py).

| Scenario | Example Changed Paths | `.github/workflows/build.yml` (JARVIS) | `.github/workflows/workspace-ci.yml` (WorkSpace) |
|---|---|---|---|
| **A: WorkSpace only** | `workspace/**`, `.github/workflows/workspace-ci.yml` | `changes` job sets `jarvis=false`; skips `build`, `minified-test-apk`, and `release` | Runs `verify-go-and-metadata` + `build-and-test-android` (debug + unit tests) |
| **B: JARVIS only** | `app/**`, `build.gradle.kts`, `scripts/ota/**`, `.github/workflows/build.yml` | Runs full JARVIS `build`, `minified-test-apk`, and `release` gate | Skipped (path filter excludes non-WorkSpace files) |
| **C: Both changed** | `app/...` + `workspace/...` | Runs JARVIS pipeline independently | Runs WorkSpace pipeline independently |
| **D: Shared infra** | `scripts/ci/**`, `.github/actions/**` | `changes` job sets `jarvis=true`; runs JARVIS pipeline | Path filter matches `scripts/ci/**`; runs WorkSpace pipeline |
| **Root docs only** | `README.md`, `docs/**` | Skipped by `paths-ignore` | Skipped by `paths` filter |

> Note: Markdown/documentation bundled into the WorkSpace APK (`workspace/CHANGELOG.md`, `workspace/extension_docs/**`, `workspace/mini_app_docs/**`) remains under `workspace/**` and intentionally triggers WorkSpace builds.

Dedicated JARVIS branches (`Antigravity`, `Google`, `Chatbox`, `Termux`) bypass the `Jarvis-WorkSpace` path filter in `.github/workflows/build.yml` (`skip_filter=true`) so existing production and branch release pipelines operate unchanged.

---

## 3. Signing & Supabase Branch Registration Prerequisites

### A. WorkSpace Production Signing Secrets
WorkSpace release publication (`publish_workspace_release` in `workspace-ci.yml`, triggered via `workflow_dispatch` with `publish_release=true`) refuses to assemble or publish an unsigned/mismatching release unless these GitHub Actions secrets are configured for a dedicated `ai.jarrvis` upload keystore:
- `WORKSPACE_RELEASE_KEYSTORE_BASE64`
- `WORKSPACE_RELEASE_STORE_PASSWORD`
- `WORKSPACE_RELEASE_KEY_ALIAS`
- `WORKSPACE_RELEASE_KEY_PASSWORD`
- `WORKSPACE_RELEASE_CERT_SHA256` (optional extra pin check)

Until those secrets are provisioned, CI automatically builds, tests, and uploads `JARVIS-WorkSpace-Debug-v*.apk` artifacts for verification without publishing a production release.

### B. `Jarvis-WorkSpace` Supabase OTA Registration
1. Attempting `gh workflow run ota-branch-admin.yml --ref Antigravity` returned HTTP 404 because GitHub Actions only registers `workflow_dispatch` workflows that exist on the repository's default branch (`main`), and `origin/main` is protected and must not be modified by automated branch pushes.
2. An idempotent Supabase SQL migration is checked in at [`supabase/migrations/20261215000000_register_jarvis_workspace_branch.sql`](../supabase/migrations/20261215000000_register_jarvis_workspace_branch.sql) to insert `Jarvis-WorkSpace` into `public.ota_branches` cleanly.
3. Alternatively, once `.github/workflows/ota-branch-admin.yml` is present on the default branch, run `gh workflow run ota-branch-admin.yml --ref Antigravity -f branch=Jarvis-WorkSpace -f action=register -f description="JARVIS WorkSpace dual-app release branch"` to register `Jarvis-WorkSpace` via OIDC.
4. Until DB registration completes, `build.yml`'s `release` job skips Supabase publication for `Jarvis-WorkSpace` cleanly (exiting 0 with notice), and `OtaManager` falls back cleanly while letting users pick `Jarvis-WorkSpace` in `Settings → Software Updates`.

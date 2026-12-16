# JARVIS WorkSpace Independent OTA Backend (`workspace-supabase/`)

This directory contains the isolated Supabase backend for **JARVIS WorkSpace** (`ai.jarrvis`).

- **Target Supabase Project:** `Jarvis WorkSpace OTA`
- **Project Reference ID:** `iytmispszoiueaxqbtrg`
- **Project Base URL:** `https://iytmispszoiueaxqbtrg.supabase.co`
- **Production JARVIS Project:** `https://yeggjbjcoaaoqntqyjdv.supabase.co` (`supabase/`) — **completely separate and untouched**.

---

## 1. Architecture & Free Plan Efficiency

- **Supabase (Postgres + Edge Functions):** Stores lightweight release metadata, compatibility constraints, release notes, release history, channels (`stable`, `beta`), and per-variant asset checksums/fingerprints.
- **GitHub Releases (`workspace-v*`):** Hosts the APK binaries (`JARVIS-WorkSpace-v*.apk`) so large binaries never consume Supabase Storage bandwidth or Free Plan quota.

## 2. Database Schema & Row Level Security

Migration: [`migrations/20261215100000_workspace_ota_schema.sql`](migrations/20261215100000_workspace_ota_schema.sql)

- `public.workspace_channels`: `stable`, `beta` channel controls.
- `public.workspace_releases`: Release version, monotonic `version_code`, `tag` (`workspace-v*`), `min_sdk`, `target_sdk`, `min_supported_version_code`, `is_mandatory`, `release_notes`, `status` (`draft`, `published`, `revoked`), `commit_sha`, `run_id`, `published_at`.
- `public.workspace_release_assets`: Variant APKs (`""`, `"-chroot"`, `"-x86_64"`), `abi`, `has_chroot`, `apk_url`, `size_bytes`, `sha256`, `cert_sha256`, `min_sdk`.
- **RLS:** Forced RLS on all tables. Public (`anon`, `authenticated`) roles can only `SELECT` enabled channels and `published` releases/assets (`draft` and `revoked` rows are hidden); all mutations are blocked from client roles and restricted to `service_role` / `security definer` RPCs (`workspace_ota_publish_release`, `workspace_ota_revoke_release`).

## 3. Edge Functions

1. **`workspace-ota-updates` (`GET` / `HEAD`)**
   - Public read-only metadata feed (`?channel=stable|beta&suffix=|-chroot|-x86_64&limit=10`).
   - Returns `latest`, `history`, `channels`, and variant `assets` with `ETag` / `304 Not Modified` caching.
2. **`workspace-ota-publish` (`POST`)**
   - Administrative release publisher triggered by `.github/workflows/workspace-ci.yml`.
   - Authenticates using short-lived **GitHub Actions OIDC** RS256 tokens (`iss=https://token.actions.githubusercontent.com`), verifying repository, workflow path (`workspace-ci.yml`), branch (`Jarvis-WorkSpace`), actor, commit SHA, run ID, and independently verifying the GitHub Release asset size and SHA-256 digest via the GitHub API before recording metadata.

## 4. Credential & Termux Deployment Guide

- Never commit `SUPABASE_ACCESS_TOKEN`, `service_role` keys, or secret keys to Git or Android APKs.
- Configure `WORKSPACE_SUPABASE_PUBLISHABLE_KEY` in GitHub Actions Secrets (and optionally in gitignored `local.properties` or `~/.gradle/gradle.properties` for local builds).
- On Android Termux (where the official npm Supabase CLI is unsupported), verify and deploy using the Supabase Management API helper:
  ```bash
  # Place SUPABASE_ACCESS_TOKEN in workspace-supabase/.env.local (gitignored) or env var
  python3 workspace-supabase/scripts/deploy_workspace_supabase.py --verify-only
  python3 workspace-supabase/scripts/deploy_workspace_supabase.py --deploy
  ```
- Run Edge Function logic tests locally with Node.js:
  ```bash
  node --test workspace-supabase/functions/workspace-ota-publish/logic.test.ts
  ```

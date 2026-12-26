---
name: android-offline-first-sync
description: Design offline-first Android data sync with local single source of truth, outbox queues, WorkManager backoff, and conflict rules.
---
# Offline-First Android Sync

Use this playbook when building notes, messages, connectors, tasks, or dashboards that must stay fast and trustworthy on flaky mobile networks.

## Architecture Principles
1. **Single source of truth:** UI observes the local database (`Flow`), never raw network responses directly.
2. **Write locally first:** persist user edits immediately with a `syncState` (`PENDING`, `SYNCING`, `SYNCED`, `FAILED`) and client-generated UUID.
3. **Outbox queue:** append mutations to an ordered outbox table with idempotency keys so retries never duplicate records on the server.
4. **Honest offline indicators:** show subtle sync badges and last-synced timestamps instead of fake instant-success spinners.

## Scheduling & Backoff
- Run background pushes via `WorkManager` with `NetworkType.CONNECTED` constraints and unique work names (`ExistingWorkPolicy.KEEP` or `APPEND_OR_REPLACE`).
- Use exponential backoff for transient 429/5xx/timeout errors; stop retrying permanent 4xx errors and surface a clear user action (e.g. re-authenticate).
- Pause aggressive polling when battery saver is active or the app is backgrounded.

## Conflict Resolution
- Define policy explicitly per entity: server-wins for reference catalogs, last-write-wins (using server revision/timestamp, not trusting skewed device clocks), or explicit merge UI for rich user text.
- On rejected optimistic updates, roll back local state cleanly or mark conflicted with one-tap Retry / Keep Local / Use Server choices.

## Verification Tests
- Toggle airplane mode mid-write, restart the app, verify local data persists, restore connectivity, and confirm outbox drains exactly once.
- Simulate HTTP 500 -> 200 retry sequence and verify zero duplicate server records.

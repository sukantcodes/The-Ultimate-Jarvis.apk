---
name: room-sqlite-migration-safe
description: Write safe Room/SQLite schema migrations with explicit SQL, foreign-key integrity, indexes, WAL settings, and migration tests.
---
# Safe Room and SQLite Migrations

Use this playbook whenever modifying Room entities, SQLite tables, indexes, or local persistence schemas in Android apps.

## Rules for Zero Data Loss
1. Never rely on `fallbackToDestructiveMigration()` for user data in production.
2. Export schema JSON snapshots (`exportSchema = true`) on every version bump and commit them to version control.
3. Write explicit `Migration(oldVersion, newVersion)` SQL matching Room's exact column types, nullability (`NOT NULL`), and default values.
4. Wrap complex table rebuilds inside a transaction: create new table -> copy mapped rows -> drop old table -> rename -> recreate indexes.

## Schema & Query Hygiene
- Add indexes on every foreign key column and columns frequently used in `WHERE`, `JOIN`, or `ORDER BY` clauses.
- Inspect slow queries with `EXPLAIN QUERY PLAN` to confirm index usage and catch full table scans.
- Enable Write-Ahead Logging (WAL) for smooth concurrent reads during background writes.
- Use soft-delete tombstones or backup snapshots before irreversible bulk cleanup migrations.
- Keep migration SQL deterministic and independent of mutable app code or runtime preferences.

## Verification Checklist
- Run `MigrationTestHelper` from version `N` to `N+1` AND multi-hop upgrades (`1 -> latest`) using real fixture rows including nulls and edge-case strings.
- Assert row counts, primary keys, foreign key checks (`PRAGMA foreign_key_check`), and default column values after migration.
- Validate JSON/serialized columns stored inside text fields still deserialize backward-compatibly for legacy records.

# ADR 0005 — Adopt the existing Prisma schema through an explicit Flyway baseline

- Status: Accepted; populated-database adoption not yet executed
- Date: 2026-12-07

## Context

The current PostgreSQL schema was created by two Prisma migrations. It contains six editorial tables and CUID-compatible text identifiers. Recreating these tables or generating replacement identifiers would risk breaking article URLs, authorship, revisions and media references.

## Decision

Flyway is the migration authority for the Java-owned editorial schema after the ownership cutover. The first Flyway migration, `V1__adopt_prisma_legacy_schema.sql`, describes the effective existing schema on a clean database and deliberately preserves:
- current table and column names;
- `TEXT` primary keys and existing CUID values;
- enum names and current status/role values;
- publication, author and article relationships;
- existing article slug uniqueness and indexes;
- current article-version and media metadata records.

For a clean database, V1 creates the legacy-compatible schema.

For an existing populated Prisma database, the operator must:
1. take and verify a restorable backup;
2. confirm the expected tables, columns, enum values, unique constraints and foreign keys;
3. run the read-only row-count, relationship and SHA-256 reconciliation snapshot;
4. explicitly run `flyway baseline` at version `1` against the verified database;
5. confirm Flyway records version 1 and that no V1 DDL ran against populated tables;
6. rerun the reconciliation snapshot and compare reports before enabling future migrations.

Flyway `baseline-on-migrate` is deliberately false. An unknown or partially populated schema must fail for operator investigation rather than being silently adopted.

The old Prisma migration files and `_prisma_migrations` ledger are retained as historical provenance during transition. Once Flyway owns migrations, no new Prisma migration may be applied. Prisma write and migration paths are removed only in the Java command cutover.

## Data integrity and recovery

- Existing identifiers are never regenerated as part of adoption.
- Row counts and deterministic SHA-256 checksums are compared by entity.
- Publication/article, author/article and article/revision relationship checks must report zero orphans.
- Media URLs are not foreign keys in the legacy schema; local hero/gallery references receive separate reconciliation checks.
- Password hashes are included only within the computed digest; they are never emitted in the report or logs.
- A baseline operation changes migration metadata, not editorial rows. If the schema does not match the expected legacy schema, stop and restore/investigate rather than applying V1.
- Future schema changes use expand/migrate/contract steps. Destructive changes require an explicit backup and verified recovery plan.

## Consequences

The Java service can create the existing schema from an empty PostgreSQL database and has a repeatable PostgreSQL integration test for that path. A populated database baseline, row-count comparison, checksum comparison, rollback rehearsal and backup restore have not yet been executed because no database connection or data snapshot is available to this branch.

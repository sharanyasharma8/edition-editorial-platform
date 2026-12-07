# Database migration and reconciliation guide

**Current migration stage:** Java bootstrap and clean-database Flyway baseline added. Existing populated-database adoption and editorial cutover have not been executed.

## Current schema inventory

The effective Prisma schema at the foundation branch contains:

| Table | Purpose | Important relationships / data |
|---|---|---|
| `Publication` | THE EDIT and FORM publication identities | Unique `slug`; referenced by articles |
| `User` | Login identity and global legacy role | Unique email; scrypt hash in `passwordHash` |
| `Author` | Editorial byline/profile | Unique `slug`; referenced by articles |
| `Article` | Current mutable article row | Unique `(publicationId, slug)`; publication and author foreign keys |
| `ArticleVersion` | Partial snapshots created before edits | `articleId` foreign key; current snapshots retain only title, deck, body, savedBy and createdAt |
| `MediaAsset` | Uploaded-media metadata | URL, alt, credit, filename, MIME, bytes, uploader and optional dimensions |

Legacy primary keys are Prisma CUID values stored as PostgreSQL `TEXT`. Existing identifiers must be retained.

Existing referential integrity:
- `Article.publicationId -> Publication.id` (cascade delete).
- `Article.authorId -> Author.id` (restrict delete).
- `ArticleVersion.articleId -> Article.id` (cascade delete).

Existing uniqueness/indexes include publication slug, user email, author slug, publication+article slug, article status+publishedAt, publication+category and articleVersion articleId+createdAt.

The legacy `scheduledAt`, `publishedAt`, `createdAt` and `updatedAt` fields are PostgreSQL `TIMESTAMP(3)` without time zone. Application values are generally serialized as ISO strings, but the storage type itself does not record a timezone. A later expand migration must explicitly interpret historical timestamps as UTC only after confirming the deployed database convention; all new scheduled instants should use a timezone-aware representation and retain the publication's IANA timezone separately.

## Ownership boundary

At this stage Prisma remains the only active editorial writer. The Java application is an operational bootstrap with no editorial read or write endpoints. Flyway is disabled by default. Do not enable Java command paths or Flyway migration deployment against the live application database until the cutover plan and schema adoption gates are complete.

The clean-install migration is:

`services/editorial-api/src/main/resources/db/migration/V1__adopt_prisma_legacy_schema.sql`

It consolidates the effective schema from the two current Prisma migrations into one clean-database V1. It preserves the existing identifiers and relationships; it does not copy or transform data.

## Clean database procedure

Use a disposable empty PostgreSQL database:

1. Create a database and a least-privilege owner for the service.
2. Configure `EDITION_DATABASE_URL`, `EDITION_DATABASE_USERNAME` and `EDITION_DATABASE_PASSWORD`.
3. Set `EDITION_FLYWAY_ENABLED=true` only for this clean database.
4. Start the Java service or run the PostgreSQL migration integration test.
5. Confirm Flyway reports version 1 and the six legacy tables, foreign keys, indexes and TEXT IDs exist.

Example local integration test:

```bash
docker compose up -d db
docker compose exec -T db createdb -U edition edition_java_test

export EDITION_DATABASE_URL=jdbc:postgresql://localhost:5432/edition_java_test
export EDITION_DATABASE_USERNAME=edition
export EDITION_DATABASE_PASSWORD=local-compose-password

mvn -B -ntp -f services/editorial-api/pom.xml \
  -Dedition.postgres.integration=true verify
```

Use the actual password from the local Compose environment. The repository default is a development-only example.

## Existing populated Prisma database procedure

**Never run V1 DDL against an existing populated schema.** Flyway baseline is metadata adoption, not a schema migration.

1. Stop scheduled jobs and editorial mutations for the maintenance window.
2. Take a PostgreSQL backup and perform a restore rehearsal into a disposable database. Retain the restore point until release acceptance.
3. Run the schema preflight: compare all six tables, columns, enum definitions, primary keys, unique indexes and foreign keys with V1. Confirm there is no unrelated or partially migrated schema.
4. Generate the source reconciliation report:

   ```bash
   npx prisma generate
   DATABASE_URL="$DATABASE_URL" npx tsx scripts/reconcile-prisma-data.ts --output before.json
   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 \
     -f services/editorial-api/migration/reconciliation.sql
   ```

5. Require the relationship orphan counts to be zero. Review the missing local media reference counts; resolve or document every missing local asset before cutover.
6. With the same Flyway version and migration location as the Java service, explicitly baseline the verified database at version 1:

   ```bash
   flyway \
     -url="$EDITION_DATABASE_URL" \
     -user="$EDITION_DATABASE_USERNAME" \
     -password="$EDITION_DATABASE_PASSWORD" \
     -schemas=public \
     -locations=filesystem:services/editorial-api/src/main/resources/db/migration \
     -baselineVersion=1 \
     -baselineDescription="Verified Prisma legacy schema adoption" \
     baseline
   ```

7. Confirm `flyway info` shows version 1 as the baseline and does not show V1 pending. Do not set `baseline-on-migrate=true` on the application as a shortcut.
8. Rerun the snapshot:

   ```bash
   DATABASE_URL="$DATABASE_URL" npx tsx scripts/reconcile-prisma-data.ts \
     --compare before.json --output after.json
   ```

   The comparison must report identical row counts, SHA-256 checksums and relationship counts. Keep both reports with the release evidence; they contain hashes and counts, not row contents or password hashes.
9. Only after this evidence is accepted may the next additive Flyway migration be planned and applied.

A baseline against an unknown schema is a stop condition. Do not “fix” it by dropping tables, recreating IDs or running V1.

## Expand-first changes required before Java write cutover

The current tables are not sufficient for the target invariants. Later migrations must be separately reviewed and tested to add, at minimum:

- organizations, memberships, invitations and publication-scoped permission assignments;
- complete immutable revisions that include headline, deck, body, section, tags, SEO/social metadata, hero image, alt text, rights/credit data, gallery and all asset references;
- approved, scheduled and currently published revision pointers;
- optimistic-lock version columns and unique idempotency keys;
- publication timezone (IANA zone) and UTC instant storage for future scheduling;
- append-only workflow/audit history;
- PostgreSQL-backed scheduler jobs with claim leases, attempt counters, retry times and terminal/dead-letter state;
- transactional outbox rows with event schema version, aggregate version, claim lease and deduplication key;
- cache invalidation events and consumer checkpoints.

Existing partial `ArticleVersion` rows remain immutable legacy history. They must not be presented as complete revision snapshots. A backfill can only create a full snapshot from the article's current fields at a documented migration timestamp; it cannot reconstruct old metadata that was never stored in the legacy version table.

## Rollback and recovery

- **Before Flyway baseline:** restore the verified backup if schema preparation changed anything; baseline itself has not run.
- **After baseline but before new DDL:** remove only the Flyway history metadata in a disposable test database. On a live database, prefer preserving the baseline record and correcting forward; do not drop the Prisma tables.
- **After additive migrations:** use a tested forward repair or restore the pre-migration backup. Do not assume every migration is safely reversible.
- **After Java command cutover:** switch BFF routing back only if the old Prisma writer remains compatible with all committed schema changes and no Java-only data contract has been written. Otherwise restore or perform a reviewed forward recovery. Never enable both writers during rollback.
- Database recovery acceptance requires an observed restore, row-count/hash reconciliation and an end-to-end reader/CMS smoke run.

## Current evidence

Implemented:
- Flyway V1 schema definition for clean databases.
- PostgreSQL integration test definition, enabled in CI with `-Dedition.postgres.integration=true`.
- Read-only reconciliation SQL.
- SHA-256 entity snapshot/comparison script.

Not yet tested or independently verified:
- migration on an empty PostgreSQL database in a completed CI run;
- explicit Flyway baseline against a populated Prisma database;
- before/after row-count and SHA-256 reconciliation on real data;
- media-object consistency at scale;
- backup restore, rollback and Java ownership cutover.

No database row counts, checksums or production migration outcomes are claimed until those checks actually run.

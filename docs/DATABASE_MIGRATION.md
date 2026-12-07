# Database migration and reconciliation guide

**Current stage:** Flyway V1–V11 are implemented and covered by PostgreSQL CI clean-install and populated synthetic-fixture tests. No real deployed Prisma database has been baselined, modified, reconciled or cut over.

## Legacy schema inventory

The existing Prisma-owned PostgreSQL database contains six legacy tables:

| Table | Purpose | Important relationships / data |
|---|---|---|
| `Publication` | THE EDIT and FORM identities | Unique slug; referenced by articles |
| `User` | Login identity and global legacy role | Unique email; scrypt hash in `passwordHash` |
| `Author` | Editorial byline/profile | Unique slug; referenced by articles |
| `Article` | Mutable article and reader projection | Unique `(publicationId, slug)`; publication and author foreign keys |
| `ArticleVersion` | Partial edit snapshots | Only title, deck, body, savedBy and createdAt; not a complete revision |
| `MediaAsset` | Uploaded-media metadata | URL, alt text, credit, filename, MIME, bytes, uploader and optional dimensions |

Legacy primary keys are Prisma CUID values stored as PostgreSQL `TEXT`. Migrations retain existing IDs; they do not replace them.

The legacy referential relationships are:
- `Article.publicationId -> Publication.id`;
- `Article.authorId -> Author.id`;
- `ArticleVersion.articleId -> Article.id`.

The legacy `scheduledAt`, `publishedAt`, `createdAt` and `updatedAt` fields are PostgreSQL `TIMESTAMP(3)` without time zone. The schema does not encode a zone for historical instants. The migration preserves those values but does not guess the publication's local timezone.

## Flyway migration set

| Version | Migration | Purpose |
|---|---|---|
| V1 | `V1__adopt_prisma_legacy_schema.sql` | Clean-install definition matching the effective six-table Prisma schema, including legacy TEXT IDs, enums, relationships and indexes |
| V2 | `V2__add_tenancy_revisions_and_durable_delivery.sql` | Organization and membership records, revocable-session storage, complete revision snapshots, approval provenance, explicit published/approved/current/scheduled pointers, publication timezone, scheduled-job leases, outbox, consumer receipts, audit and command idempotency |
| V3 | `V3__add_explicit_article_contributor_assignments.sql` | Explicit publication-scoped article-to-user assignments; does not infer identity from legacy author profile names or slugs |
| V4 | `V4__defer_revision_pointer_constraints.sql` | Defers revision pointer foreign keys so an article and its first immutable revision can be inserted in one transaction |
| V5 | `V5__separate_workflow_state_from_reader_visibility.sql` | Adds `Article.workflowStatus`, preserving legacy `Article.status` and content columns as a reader projection during the Next.js/Prisma transition |
| V6 | `V6__constrain_article_assignments_to_publication_membership.sql` | Requires each explicit article assignment to reference an existing publication membership |
| V7 | `V7__add_single_use_service_request_nonces.sql` | Stores one-time service-token `jti` values and expiry times so replayed BFF assertions are rejected without storing bearer tokens or signatures |
| V8 | `V8__add_publication_cache_epochs.sql` | Adds a monotonic per-publication cache epoch, seeded at zero for existing publications and advanced idempotently by the outbox consumer |
| V9 | `V9__snapshot_author_details_in_article_revisions.sql` | Adds required author name, slug, role, bio and avatar snapshots to every immutable revision; backfills legacy revisions from current author profiles under a one-migration trigger override |
| V10 | `V10__add_shared_postgres_rate_limit_buckets.sql` | Adds shared, indexed PostgreSQL rate-limit buckets for production BFF requests when Redis is not provisioned |\n| V11 | `V11__store_media_asset_bytes_in_postgres.sql` | Adds nullable `BYTEA` storage for small media uploads in the database-backed Free profile; existing media metadata remains intact |

Flyway is disabled by default (`EDITION_FLYWAY_ENABLED=false`). `baseline-on-migrate` is false and Flyway clean is disabled. An application startup must not silently adopt or mutate a live Prisma database.

### Important data-conversion decisions

V2 creates one legacy organization and attaches existing publications to it while preserving publication IDs. Existing global EDITOR and ADMIN users receive publication memberships across the legacy publications, matching their former global editorial access. A legacy AUTHOR receives only an organization membership; publication access and article ownership are not inferred from a display name, email or profile slug. An editor/admin must explicitly create the publication membership and article assignment after verifying identity.

Each current `Article` row is copied into a labelled `ArticleRevision` snapshot with all currently available publication fields: slug, headline, deck, section, tags, body, hero image, alt text, credit, gallery, read time and featured flag. The new snapshot is not claimed to reconstruct earlier metadata that the old `ArticleVersion` table never stored. Legacy partial `ArticleVersion` rows remain intact and are protected against updates/deletes.

For legacy rows already marked `PUBLISHED`, the snapshot becomes the published and approved revision pointer. An explicit `LEGACY_PUBLISHED_STATE` provenance record is written with no reviewer identity; this is not presented as a recovered historical approval. For a legacy scheduled row, the old `scheduledAt` is preserved, but the migration does not create a durable schedule job, assign a scheduled revision, or confirm a timezone. It therefore cannot accidentally publish a legacy schedule based on an assumed UTC/local-time convention.

V5 separates the new editorial lifecycle state from the old reader projection. A Java draft edit to a live article advances `currentRevisionId` and sets `workflowStatus` to DRAFT while retaining the published pointer, old reader status and old reader-facing content columns. The public GraphQL/read path must later switch to immutable published-revision reads as part of the cutover. The legacy app is not redirected by this branch.

## Clean-database verification

The Java CI workflow provisions a disposable PostgreSQL 16 database and runs:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify
mvn -B -ntp -f services/editorial-api/pom.xml \
  -Dedition.postgres.integration=true verify
```

The opt-in run applies Flyway V1–V11 to a clean `public` schema and verifies the legacy tables, TEXT identifiers, revision metadata fields, tenant/delivery tables, deferred revision-pointer constraints, assignment-membership foreign key, `workflowStatus` column, `RateLimitBucket` table and media `BYTEA` storage.

The same PostgreSQL job runs a separate populated-fixture upgrade test: it creates an isolated schema, applies V1, inserts representative legacy rows for two publications, editor and author identities, published and scheduled articles, a partial old version and media metadata, then applies V2–V11. It verifies preserved identifiers/content/relationships, explicit published-revision provenance, no inferred author publication membership, no fabricated historic audit/outbox rows, no auto-created schedule job, and append-only revision history. This is a synthetic migration test, not a production-data rehearsal.

The command-service PostgreSQL tests also exercise complete revision saves, publication projection preservation, idempotency, concurrent-version rejection, tenant membership checks, explicit author assignments, IDOR rejection, schedule cancellation and transactional audit/outbox writes.

## Existing populated Prisma database procedure

**Never run V1 DDL against a populated Prisma schema.** A Flyway baseline is migration metadata adoption, not a schema migration.

1. Freeze editorial mutations and scheduled publishing for the controlled maintenance window.
2. Take a PostgreSQL backup and prove it can be restored into a separate database. Keep the restore point until acceptance.
3. Compare all six legacy tables, columns, enums, primary keys, unique indexes and foreign keys with the V1 definition. Stop if the schema is partial, drifted or has unrelated objects.
4. Generate the before snapshot and run read-only relationship checks:

   ```bash
   npx prisma generate
   DATABASE_URL="$DATABASE_URL" npx tsx scripts/reconcile-prisma-data.ts --output before.json
   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 \
     -f services/editorial-api/migration/reconciliation.sql
   ```

   The report contains row counts and SHA-256 digests for Publication, User, Author, Article, ArticleVersion and MediaAsset. It does not print source rows or password hashes. All orphan counts must be zero; missing local media references must be resolved or individually documented.

5. Explicitly baseline the verified legacy schema at version 1. Do not run V1 against its existing tables:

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

6. Confirm `flyway info` shows version 1 as the baseline and V2–V11 as pending. Review the V2–V11 SQL and execute `flyway migrate` in the same controlled window. Keep the Java reader and worker flags disabled, keep the BFF command clients unwired from browser-facing CMS routes, and retain Prisma as the only active writer during schema adoption.
7. Re-run the before/after reconciliation and compare reports:

   ```bash
   DATABASE_URL="$DATABASE_URL" npx tsx scripts/reconcile-prisma-data.ts \
     --compare before.json --output after.json
   ```

   Legacy entity row counts, hashes and relationship checks must reconcile. In addition, collect explicit V2–V11 counts for revisions, frozen author/byline snapshots, approvals, memberships, cache-epoch rows and migrated relationships. Review legacy-author memberships and old scheduled rows before enabling any Java command path.
8. Retain database version, schema diff, row-count/hash reports, media exceptions, backup ID and operator sign-off with release evidence.

A baseline against an unknown schema is a stop condition. Do not drop tables, replace identifiers or enable `baseline-on-migrate` to bypass investigation.

## Current implementation boundary

Implemented and merged into `main` through PR #5, with PostgreSQL CI verification:
- Flyway V1–V11 clean-install and populated synthetic legacy upgrade coverage;
- legacy-compatible immutable revision snapshots, migration provenance and frozen author/byline snapshots;
- V7 one-use service-token nonce storage and membership/assignment constraints;
- V8 publication cache epochs, including the trigger for new publications;
- V9 author/byline backfill using the current legacy Author profile and immutable snapshot constraints;
- Java create-draft, draft-revision and editorial workflow commands with transaction, optimistic version, authorization and idempotency checks;
- explicit approval evidence, audit and outbox writes;
- opt-in leased scheduler and idempotent publication cache-epoch outbox worker;
- opt-in Next.js session IDs, same-user re-login rotation, per-request revocation checks and logout revocation;
- public Java reader list/detail queries through the exact published revision pointer, including author snapshots and publication epoch;
- disabled-by-default Next.js Java reader adapter and OpenAPI contract;
- read-only SHA-256 reconciliation tooling.

Not yet implemented or externally verified:
- baseline and migration against a real populated Prisma database, including full row-count/hash/media comparison;
- proven database backup restore and migration interruption/recovery rehearsal;
- deployed Java service and operational monitoring/alerting for workers and reader endpoints;
- wiring Java command BFF clients into current CMS routes and proving complete editor parity, including media/contributor management, validation, CSRF/origin and rate limits;
- enabling the Java reader in the deployed application and proving GraphQL/search/article/sitemap/cache-epoch parity;
- single-writer Prisma retirement and reader/writer cutover;
- production load, security, privacy and accessibility review.

## Rollback and recovery

- **Before baseline:** the live Prisma schema remains unchanged; restore only if the preflight/backup operation changed data.
- **After baseline but before V2:** preserve the baseline ledger on a real database and correct forward. Never drop the legacy tables to undo metadata adoption.
- **After additive migrations:** use a reviewed forward repair or restore the verified pre-migration backup. No automatic down-migrations are claimed.
- **After Java command cutover:** route back to Prisma only if every committed schema/data change remains backward-compatible and Prisma can still read/write safely. Never enable both writers during rollback.
- Recovery acceptance requires a real restore, row-count/hash reconciliation, and end-to-end reader/CMS smoke tests.

No production row counts, data hashes, baseline operation, restore duration or cutover outcome are claimed by this branch.


## Flyway V7 — single-use internal service request nonces

`V7__add_single_use_service_request_nonces.sql` creates `ServiceRequestNonce(jti, expiresAt, createdAt)`. It contains no bearer token or signature. The Java internal-authentication filter inserts a verified service-token `jti` with its expiry before invoking the controller; a duplicate key is rejected as a replay. Expired rows are removed during authenticated internal requests, and the expiry index supports cleanup.

The clean PostgreSQL test and populated V1-to-latest fixture include V1–V11. V8 seeds one cache-epoch row per legacy publication; V9 backfills required byline snapshots for the synthetic legacy ArticleRevision rows. The backfill is explicitly documented as reconstruction from the current Author row, not exact historic byline evidence. This verifies schema creation and the one-time replay table's availability. It is not a production token-throughput or race/load test.


## V8 — durable publication cache epoch

The outbox consumer `publication-cache-epoch-v1` inserts a durable
`OutboxConsumerReceipt` and increments `PublicationCacheEpoch.epoch` in the
same transaction. A retry after commit sees the receipt and cannot increment
the same event twice. The epoch is a durable invalidation cursor, not a claim
that every existing Next.js cache or reader route has migrated to Java. The
Next.js/Prisma reader remains active until its query and cache behavior are
migrated and verified as part of the controlled cutover.


## V9 — immutable author/byline snapshots

V9 adds `authorName`, `authorSlug`, `authorRole`, `authorBio` and
`authorAvatar` to `ArticleRevision`, backfills the current legacy byline,
then makes the fields non-null and adds a non-empty identity check. Since V2
makes revision rows append-only, V9 disables only the named revision
immutability trigger inside the Flyway transaction while it performs the
one-time migration backfill, then immediately re-enables it before commit.
The populated synthetic upgrade test verifies the resulting byline snapshot.
The migration cannot recover historical byline edits that the legacy schema
never stored; it uses the Author profile as it exists at migration time.

## Immutable Java public reader

The Java read-only endpoints are:

- `GET /public/v1/publications/{publicationSlug}/articles`
- `GET /public/v1/publications/{publicationSlug}/articles/{articleSlug}`

Both join through `Article.publishedRevisionId` and return the immutable
revision content plus its author snapshot. The list response includes
`PublicationCacheEpoch.epoch`. A newer draft/current revision is never
returned in place of the published pointer. The Next.js server-only reader
adapter and GraphQL repository switch are behind
`EDITION_JAVA_READER_ENABLED=false` by default. Enabling it requires
`EDITION_USE_DB=true`, the deployed Java API and completed Flyway V1–V11
adoption. There is no automatic fallback to Prisma after the Java reader flag
is enabled; read errors fail closed. The Render Free demo remains on the
existing read path.

The cache epoch is now exposed by the API and advanced idempotently by the
outbox consumer. Existing Next.js cache invalidation is not yet fully migrated
to use the epoch as its sole invalidation cursor; that must be verified before
turning on the reader feature flag in a real deployment.

# EDITION Editorial API

**Current stage:** Spring Boot service with one private, PostgreSQL-backed draft-revision HTTP command protected by a single-use signed BFF token. The server-only Next.js helper exists, but is not called by existing CMS routes. Next.js/Prisma remains the only active application writer.

## Runtime

- Java 21
- Spring Boot 4.2.0
- Spring MVC and Actuator
- JDBC and PostgreSQL
- Flyway V1–V7
- JUnit 5, Spring MVC tests and PostgreSQL integration tests

Exposed endpoints:
- `GET /v1/health`: process liveness only.
- `GET /v1/info`: non-sensitive service metadata.
- `GET /actuator/health/liveness`: process probe.
- `GET /actuator/health/readiness`: readiness probe including PostgreSQL connectivity.

The OpenAPI 3.1 contract at `src/main/resources/openapi/editorial-api-v1.yaml` describes the private revision-save command, its request/response schemas and stable error envelope, in addition to the operational endpoints.

Private command endpoint:
`POST /internal/v1/publications/{publicationId}/articles/{articleId}/revisions`
It is protected by a short-lived HS256 token from the server-side BFF (issuer `edition-next-bff`, audience `edition-editorial-api`, scope `editorial:write`, maximum 60-second lifetime). Java persists the unique `jti` in `ServiceRequestNonce` and rejects replay. The subject is taken only from the verified signature; Java resolves organization and rechecks membership and article assignment from PostgreSQL.

## Implemented internal domain slice

The Java module contains:
- a pure article workflow decision policy with stable `WorkflowErrorCode` values;
- explicit publication roles and a verified actor derived from the signed BFF service token;
- daylight-saving-safe publication-local time resolution;
- strict editorial text, alt-text, credit, gallery and SEO metadata validation;
- a transactional `ArticleRevisionCommandService.saveDraftRevision` method.

The revision-save method loads active organization/publication membership from PostgreSQL, requires an explicit assignment for authors, locks authorization rows and the publication slug namespace, locks the article, validates the expected aggregate version, stores a complete immutable revision and SHA-256 content hash, updates the working revision pointer, and inserts audit and outbox records in the same transaction. It uses a scoped idempotency key and rejects key reuse with different request content.

When the article already has a published revision, saving a draft preserves the existing reader-facing `Article.status`, content columns and `publishedRevisionId`; V5's `workflowStatus` tracks the working editorial state separately. This is a transition safeguard until Next.js public reads switch to the exact published revision.

**Boundary:** the private Java endpoint invokes draft revision save using the actor supplied by the authentication filter. The Next.js server-only client at `src/lib/java-editorial-client.ts` derives identity from `getSession()` and signs the BFF assertion, but the existing CMS routes and editor UI do not call it yet. Session revocation is not integrated. Approval/publish/schedule database commands, worker/outbox/cache consumers, Java reader APIs and production writer cutover are not implemented.

## Build and tests

From the repository root:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify
```

This runs H2-backed service tests, workflow policy tests, DST tests and content validation tests. PostgreSQL migration and command integration tests are opt-in:

```bash
docker compose up -d db
docker compose exec -T db createdb -U edition edition_java_test

# PowerShell: set these values with $env:... before running Maven.
export EDITION_DATABASE_URL=jdbc:postgresql://localhost:5432/edition_java_test
export EDITION_DATABASE_USERNAME=edition
export EDITION_DATABASE_PASSWORD=edition_local_pw

mvn -B -ntp -f services/editorial-api/pom.xml \
  -Dedition.postgres.integration=true verify
```

Use a disposable empty database. CI runs PostgreSQL 16 and:
1. applies Flyway V1–V7 to a clean schema and verifies the migrated schema;
2. creates a separate schema, applies V1, inserts representative legacy rows, applies V2–V7, and verifies the populated fixture upgrade;
3. tests draft revision persistence, exact publication projection preservation, authorization, IDOR rejection, optimistic concurrency, idempotent replay, slug uniqueness and audit/outbox transaction effects.

The populated test is a synthetic fixture. It does not establish that a deployed Prisma database has been baselined or reconciled.

## Database ownership and migration safety

The seven Flyway migrations are located in `src/main/resources/db/migration`:
- V1: clean-install schema equivalent to the effective legacy Prisma schema;
- V2: organization/publication membership, complete revisions and pointers, approval provenance, session revocation storage, scheduling/outbox/audit/idempotency tables;
- V3: explicit article contributor assignments;
- V4: initially deferred revision pointer constraints;
- V5: separate editorial `workflowStatus` from the legacy reader projection;
- V6: assignment-to-publication-membership foreign key;
- V7: one-time service-request nonce storage for replay protection.

V1 creates the schema on an **empty** database. For a populated Prisma database, do not run V1 DDL. Back up, preflight and explicitly baseline Flyway at version 1, then review and apply V2–V7 with the documented maintenance procedure. See [the database migration guide](../../docs/DATABASE_MIGRATION.md).

Flyway is deliberately disabled by default (`EDITION_FLYWAY_ENABLED=false`); `baseline-on-migrate` is false and Flyway clean is disabled. The Java service must not be enabled as an editorial writer while Prisma remains active. Do not configure uncontrolled dual writes.

## Current ownership rule

1. Next.js/Prisma remains the sole active application writer.
2. Java operational endpoints can run independently, but editorial command routes are not published.
3. Prisma schema/migration deployment remains the active live-app mechanism.
4. Java command cutover requires service-to-service authentication, revocable identity/session semantics, stable REST/OpenAPI contracts, Java workflow command parity, reader API revision pointers, cache invalidation consumers, scheduler/outbox workers, real-data reconciliation and a tested recovery plan.
5. Disable Prisma writes and Prisma migrations in the same controlled release that enables Java as the writer.
6. Retire Prisma persistence only after independent end-to-end and recovery verification.

No live database migration, real-data checksum report, production deployment, load test, security review or cutover is claimed by this module.
 

## Internal BFF command boundary (foundation only)

The Java service now exposes one private command endpoint:

`POST /internal/v1/publications/{publicationId}/articles/{articleId}/revisions`

It is protected by a short-lived HS256 token from the server-side Next.js BFF:
- issuer: `edition-next-bff`;
- audience: `edition-editorial-api`;
- scope: `editorial:write`;
- maximum lifetime: 60 seconds (the Next.js helper issues 45-second tokens);
- unique `jti` persisted once in `ServiceRequestNonce`; a replay is rejected;
- subject: authenticated user ID only. Java loads organization/publication membership and article assignment from PostgreSQL.

Configure the same randomly generated secret as Base64 bytes in both runtimes:
- Next.js: `EDITION_BFF_HMAC_SECRET_BASE64`
- Java: `EDITION_SERVICE_AUTH_SECRET_BASE64`

Use at least 32 random bytes. Do not commit the key, put it in `.env.example`, or configure it on the Render Free demo. Production must use HTTPS between BFF and Java. A missing Java key fails closed with 503; an invalid/replayed token is 401.

The Next.js server-only client is `src/lib/java-editorial-client.ts`. It calls the existing `getSession()` implementation itself; callers do not pass a browser-supplied user ID or role. The browser-facing route must still apply the existing same-origin/CSRF check and rate limit before using the helper.

The new Java endpoint is not wired into the existing CMS routes or editor UI yet. Existing Next.js/Prisma routes remain the only active product write path while command/query parity and session revocation work is completed. Do not enable both writers.


## Transactional editorial workflow commands

The private BFF endpoint
`POST /internal/v1/publications/{publicationId}/articles/{articleId}/workflow`
accepts a target revision, expected aggregate version, idempotency key and one
supported action: submit for review, request changes, approve, reject, publish
now, schedule, cancel schedule, unpublish, archive or restore. Scheduled
completion is deliberately not an HTTP command.

The command service locks the publication and article, rechecks current
organization/publication membership and author assignment, validates the exact
current immutable revision, and stores the workflow transition, human approval
decision (when applicable), audit event, outbox event and idempotency response
in one PostgreSQL transaction. Publishing and scheduling require the latest
decision for the exact revision to be a human APPROVED decision; a pointer by
itself is not sufficient evidence. Browser clients still must not call the
internal service directly, and the existing CMS routes remain on Prisma until
a controlled single-writer cutover.

## Durable scheduler and outbox workers

The opt-in workers are enabled only when
`EDITION_WORKERS_ENABLED=true` is configured on the Java deployment. They are
disabled by default. The scheduler claims due rows with PostgreSQL
`FOR UPDATE SKIP LOCKED` leases, then locks publication, article and job in
the same order as editorial commands. It publishes only the exact current,
scheduled and approved revision with a current human approval record. Invalid
or stale work is moved to `REQUIRES_REVIEW`; transient failures use bounded
retry/backoff and then `DEAD_LETTER`. Expired leases can be reclaimed.

The outbox worker has a durable `publication-cache-epoch-v1` consumer. It
writes a consumer receipt and increments `PublicationCacheEpoch` in the same
transaction before acknowledging the event. The monotonic epoch is a durable
invalidation cursor; downstream reader/cache integration must consume it
before Java becomes the reader authority. Failed deliveries use bounded
retry/backoff and dead-letter after eight attempts.

Flyway V8 creates and seeds `PublicationCacheEpoch`; V9 adds non-null frozen author/byline snapshots to every revision and backfills legacy rows from their current Author profile. Neither worker should be
enabled until V1–V8 have been adopted and the service has a verified database
connection. Local tests call the workers directly against disposable
PostgreSQL fixtures; they do not imply that a worker has been deployed.

## Create-draft command

The private BFF-only route
`POST /internal/v1/publications/{publicationId}/articles` creates a new
unpublished draft and its first immutable revision. It checks active
organization/publication membership, enforces publication-scoped slug
uniqueness, creates a deterministic account-backed Author profile for the
creator without guessing legacy Author identities, assigns an author creator
to their new story, and records the immutable revision, audit event, outbox
event and idempotency response in one PostgreSQL transaction. The command
always returns DRAFT and does not approve or publish content.

The Next.js server-only helper `createDraftArticleInJava` issues the normal
single-use BFF token. The active create-story route remains on Prisma until a
complete, reviewed single-writer cutover.


## Public immutable reader API

The public read-only endpoints are:

- `GET /public/v1/publications/{publicationSlug}/articles`
- `GET /public/v1/publications/{publicationSlug}/articles/{articleSlug}`

Both read the exact `Article.publishedRevisionId` pointer joined to
`ArticleRevision`. They never read mutable article headline/body/hero fields
as the public content source, and they return the byline copied into the
immutable revision. List filters support category, tag and bounded text query,
with a maximum page size of 48. The list includes the durable
`PublicationCacheEpoch.epoch` for downstream cache invalidation.

The Next.js server-only reader adapter is available behind
`EDITION_JAVA_READER_ENABLED=true`. The switch is false by default, requires
`EDITION_USE_DB=true` and a deployed Java URL, and has no silent Prisma
fallback once enabled. Existing GraphQL and public routes remain on their
current read path until real database adoption, API deployment, cache-epoch
consumption and end-to-end parity are proven. The Render Free deployment
does not enable the Java reader.

## Flyway V9 — frozen author/byline snapshot

V9 adds required author name, slug, role, bio and avatar values to each
revision. Existing legacy revision rows use the current Author profile as a
migration-time backfill; this is explicitly not claimed to be a historical
reconstruction. The immutable trigger is disabled only around the one-time
backfill and re-enabled before the migration commits.

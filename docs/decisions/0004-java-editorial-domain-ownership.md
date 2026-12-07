# ADR 0004 — Java owns the editorial domain after a controlled cutover

- Status: Accepted target architecture; implementation in progress
- Date: 2026-12-07

## Context

The current application places editorial commands in Next.js route handlers and `src/lib/repository.ts`. Prisma accesses PostgreSQL when database mode is enabled. A local JSON repository is retained for the portfolio/demo profile. The Python FastAPI process is an optional editorial assistant and has no publishing endpoint.

Adding Spring Boot beside these paths without a single write owner would create competing persistence rules, inconsistent authorization and unsafe workflow transitions.

## Decision

Adopt one Java 21 / Spring Boot modular monolith as the sole owner of editorial domain commands and durable editorial data after cutover.

The Java modular monolith will own:
- organizations, publications, membership and publication-scoped permissions;
- articles, complete immutable revisions and publication pointers;
- editorial state transitions, approvals and audit records;
- durable scheduled-publication jobs and worker leases;
- media metadata and asset lifecycle;
- transactional outbox records and idempotent event consumption;
- persistence transactions and Flyway schema evolution.

Next.js remains the product and delivery layer:
- retain THE EDIT and FORM reader experiences and the existing editorial studio;
- retain GraphQL for reader-facing content discovery and REST route handlers as a browser-facing BFF;
- delegate editorial commands to Java through authenticated server-to-server requests;
- keep session cookies, CSRF protections and user-facing experience at the web edge while Java independently authorizes every command from trusted identity context.

Python remains an isolated advisory service:
- provide retrieval, summaries, categorization and analysis;
- accept only authenticated, bounded requests;
- never modify editorial records or publish content;
- require explicit operator policy and human approval for AI-assisted suggestions.

PostgreSQL is the single source of truth. Redis is an optional cache/rate-limit accelerator, never a durable workflow store. PostgreSQL-backed jobs and a transactional outbox are preferred over introducing a broker at the current scale.

## Single-writer migration rule

This decision does not authorize dual writes. There must be one active writer for each editorial record set at every migration stage.

The transition is:

1. **Bootstrap (current):** Prisma remains the active application writer and reader. The merged Java service contains Flyway V1–V9, create-draft/revision/workflow commands, private BFF endpoints and server-only clients, public immutable reader endpoints, opt-in PostgreSQL scheduler/outbox workers and opt-in database session revocation. The existing CMS write routes remain on Prisma; the Java reader flag remains disabled. Java is not yet the active product writer or deployed reader.
2. **Schema adoption:** establish Flyway history without changing live records; reconcile the current schema and data.
3. **Domain parity:** implement and test the complete Java command model, publication-scoped authorization, revision snapshots and API contracts. Use read-only comparisons against existing behavior; do not shadow-write.
4. **Cutover:** route all CMS commands and scheduled work through Java in one controlled release. Disable the corresponding Prisma write paths and stop Prisma migration deployment in the same release.
5. **Retirement:** remove Prisma persistence dependencies only after authorization, data, workflow, failure-recovery and end-to-end parity are independently verified.

No phase may route some article writes to Java and other article writes to Prisma.

## Consequences

- The modular monolith avoids unnecessary microservices while giving editorial rules one authoritative home.
- Existing Next.js pages, GraphQL client surface, routes and brand identities remain in place.
- The current Prisma implementation is a transitional legacy adapter, not the target business-logic owner.
- The existing schema does not yet meet the target revision, tenant, outbox, audit and scheduler invariants. New migrations must be additive/expand-first and must preserve legacy identifiers and relationships.
- Existing stateless JWT sessions do not provide server-side revocation by default. An opt-in `EDITION_SESSION_REVOCATION_ENABLED=true` path now stores random session IDs in the Flyway `UserSession` table, checks them on each authenticated request and revokes them on logout. It requires `EDITION_USE_DB=true` and Flyway V2 to have been explicitly adopted; it remains off in the Render Free demo. Same-user re-login revokes and replaces the prior browser session. Sliding-expiry refresh and periodic session rotation are not implemented. The private Java service-token boundary validates issuer, audience, scope, expiry and one-use JTI.

## Current implementation status

Implemented in merged main through PR #5 (the final Java/PostgreSQL CI run is verified):
- separate Java 21 / Spring Boot 4.2 service with operational liveness/info and Actuator probes;
- Flyway V1–V9, preserving legacy TEXT identifiers, plus clean PostgreSQL and populated synthetic legacy upgrade tests;
- Prisma reconciliation tooling using a Repeatable Read snapshot (not yet run against real production data);
- publication-scoped membership and explicit contributor-assignment schema;
- immutable article-revision model and a PostgreSQL draft-revision command with content hash, optimistic aggregate version, idempotency, authorization locking, schedule cancellation, audit/outbox writes and published-reader projection preservation;
- pure workflow policy, DST-safe publication-time resolution and strict content validation;
- private create-draft, revision-save and editorial-workflow HTTP endpoints protected by short-lived HS256 BFF tokens and one-use PostgreSQL JTI replay protection;
- public Java list/detail reader endpoints joined through `publishedRevisionId`, returning immutable revision and author snapshots plus publication cache epochs;
- database-backed workflow commands for submit/review, approve/reject, publish, schedule/cancel, unpublish, archive and restore, with human approval evidence, optimistic versions, idempotency, audit and outbox events;
- an opt-in scheduled-publication worker with leases and exact-revision approval checks, plus an idempotent outbox consumer that advances durable publication cache epochs;
- a V8 publication-insert trigger that initializes cache epochs for publications created after migration;
- a V9 backfill of required author/byline snapshots, with the migration's use of the current legacy Author profile explicitly documented;
- opt-in Next.js database-session revocation using the `UserSession` schema (enabled only with `EDITION_USE_DB=true` and Flyway V2 adopted);
- OpenAPI 3.1 contract, generated TypeScript declarations and a server-only Next.js client that derives the actor from the existing session.

Still outstanding before Java can become authoritative:
- wiring the Java draft-save and workflow BFF clients into existing browser-facing CMS routes while preserving current CSRF/origin, rate-limit, session and user-facing validation behavior;
- sliding-expiry/periodic browser session refresh and a verified server-side revocation rollout on an actual Flyway-adopted database;
- domain parity for contributor/media lifecycle and publication timezone administration, which are not yet delegated to Java;
- hardening scheduler/outbox crash recovery, concurrency, expired leases, backlog handling, dead-letter replay and cache-consumer operations with broader failure-injection tests;
- full Java reader/query adoption by the public application: the Java endpoints and a disabled-by-default Next.js BFF/GraphQL adapter now exist, but the real deployment must consume publication cache epochs and prove GraphQL, search, sitemap and public-page parity before enabling the flag;
- reconciliation and backup/restore/rollback rehearsal against a real populated Prisma database;
- deployed Java runtime, load/security/privacy/accessibility review, and one controlled single-writer cutover followed by Prisma writer/migration retirement.

The final merged PR #5 Java/PostgreSQL run 47852186761 passed 83 tests with zero failures, errors or skips. The final full web run 47852186850 passed all applicable jobs, including Next production build, Storybook, Compose, AI contract/evaluation, Render Blueprint, PostgreSQL browser E2E 9/9 and 12 Lighthouse samples; PR-only live Render smoke was skipped. These checks establish disposable PostgreSQL fixtures and CI behavior only. They do not establish production data migration, Java deployment, security certification or reader/writer cutover.


## PR #5 implementation update — 7 December 2026

The workflow branch extends the bootstrap with database-backed editorial
workflow commands and opt-in background workers. The final merged-main CI result is recorded above; the implementation is merged, but it remains staged and not deployed as the active writer/reader.
The workers default to disabled and the active Next.js/Prisma paths remain
unchanged. The session revocation path is also opt-in and requires the
Flyway-created `UserSession` table. These additions do not authorize a partial
writer cutover or dual writes.


The Java reader rollout switch is `EDITION_JAVA_READER_ENABLED`, default
false. Its activation is separate from Java command availability and requires
`EDITION_USE_DB=true`, Flyway V1–V9 adoption, deployed Java reader health,
cache invalidation parity and verified public-query behavior. An enabled Java
reader never falls back silently to Prisma. The current Render Free demo
does not enable this flag.

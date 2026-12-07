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

1. **Bootstrap (current):** Prisma remains the active application writer. Java contains Flyway V1–V7, pure workflow/timezone/content policies and one PostgreSQL draft-revision command exposed behind a short-lived, single-use signed BFF token. A server-only Next.js client exists, but current CMS routes do not call it; Java is not the active product writer.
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
- Existing stateless JWT sessions do not currently provide server-side revocation. The private Java service-token boundary validates issuer, audience, scope, expiry and one-use JTI, and the Java draft-save command rechecks stored memberships/assignments. Session revocation and full command/query integration remain prerequisites to cutover.

## Current implementation status

Implemented in the foundation branch and CI-verified:
- separate Java 21 / Spring Boot 4.2 service with operational liveness/info and Actuator probes;
- Flyway V1–V7, preserving legacy TEXT identifiers, plus clean PostgreSQL and populated synthetic legacy upgrade tests;
- Prisma reconciliation tooling using a Repeatable Read snapshot (not yet run against real production data);
- publication-scoped membership and explicit contributor-assignment schema;
- immutable article-revision model and a PostgreSQL draft-revision command with content hash, optimistic aggregate version, idempotency, authorization locking, schedule cancellation, audit/outbox writes and published-reader projection preservation;
- pure workflow policy, DST-safe publication-time resolution and strict content validation;
- a private revision-save HTTP endpoint protected by short-lived HS256 BFF tokens and one-use PostgreSQL JTI replay protection;
- OpenAPI 3.1 contract, generated TypeScript declarations and a server-only Next.js client that derives the actor from the existing session.

Still outstanding before Java can become authoritative:
- wiring the BFF helper into existing browser-facing CMS routes while preserving current CSRF/origin and rate-limit controls;
- server-side session issuance, revocation, expiry, rotation and logout integration;
- complete database-backed workflow commands (create, submit/review, approve/reject, publish, schedule/cancel, unpublish and archive);
- durable scheduler, outbox, retry/recovery and publication-scoped cache invalidation consumers;
- Java reader/query APIs and migration of GraphQL, search, sitemap and public pages to exact immutable published revisions;
- reconciliation and backup/restore/rollback rehearsal against a real populated Prisma database;
- one controlled single-writer cutover and Prisma writer/migration retirement.

The current branch has passing Java/PostgreSQL and full web/Compose/Playwright/Storybook/AI/Render/Lighthouse CI, but that establishes the implemented foundation and test fixtures only. It does not establish production data migration, deployment, security certification or Java writer cutover.

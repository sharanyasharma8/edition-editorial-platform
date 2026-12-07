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

1. **Bootstrap (current):** Prisma remains the active writer. The new Java service is operational/read-only and does not mutate editorial records.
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
- Existing stateless JWT sessions do not currently provide server-side revocation. The Java identity boundary must not trust client-supplied roles; session revocation and service-to-service request validation are prerequisites to command cutover.

## Current implementation status

Implemented in the bootstrap branch:
- separate Spring Boot service module;
- operational liveness/info endpoints;
- PostgreSQL/Flyway dependencies;
- a Flyway V1 clean-install schema matching the current Prisma schema;
- an opt-in PostgreSQL migration integration test.

Not implemented yet:
- Java editorial commands or reads;
- identity/session integration;
- tenant membership and publication-scoped authorization;
- immutable full-content revisions and publish pointers;
- durable scheduler, outbox, audit events or cache invalidation consumers;
- Prisma write removal or production database cutover.

The bootstrap service does not claim editorial ownership until these gates are closed.

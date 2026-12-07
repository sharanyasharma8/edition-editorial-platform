# EDITION architecture

**Architecture target:** one shared editorial platform with distinct publication identities.
**Current release state:** Next.js/Prisma remains the active application and writer. A separate Java/Spring Boot bootstrap and Flyway clean-schema baseline have been added on the migration branch. Java does not own editorial records yet.

## Product boundary

EDITION serves two publications from one shared platform:

- **THE EDIT** (`edit`) — fashion, beauty, culture and lifestyle.
- **FORM** (`form`) — architecture, interiors, art and design.

Publication identity is configuration/data, not a separate application. Existing reader routes, studio routes and shared components remain in the Next.js App Router.

## Runtime topology during migration

```mermaid
flowchart TB
  Reader[Reader browser] --> Next[Next.js / React / TypeScript]
  Editor[Editor browser] --> Next
  Next --> RSC[Server Components and SSR]
  Next --> GQL[GraphQL Yoga reader API]
  Next --> REST[REST CMS and BFF routes]
  GQL --> LegacyRead[Existing editorial repository]
  REST --> LegacyWrite[Prisma command adapter]
  LegacyRead --> PG[(PostgreSQL)]
  LegacyWrite --> PG
  Next --> Redis[(Optional Redis cache and rate limits)]
  REST --> AI[FastAPI editorial assistant]
  AI --> Corpus[(Small checked-in approved-source corpus)]
  AI --> Provider[Optional consent-gated external provider]
  Next -. operational probes only .-> Java[Spring Boot 4.2 bootstrap]
  Java -. no editorial reads or writes yet .-> PG
```

This is a transition topology, not the final ownership model. During this phase Prisma remains the only active writer. Java exposes only health/info endpoints, and Flyway is disabled by default. No editor command is dual-written.

## Target runtime topology

```mermaid
flowchart TB
  Reader[Reader browser] --> Next[Next.js reader and studio experience]
  Editor[Editor browser] --> Next
  Next --> GQL[GraphQL reader API]
  Next --> BFF[Authenticated REST BFF]
  GQL --> JavaRead[Java editorial query API]
  BFF --> JavaCommand[Java editorial command API]
  JavaRead --> PG[(PostgreSQL: source of truth)]
  JavaCommand --> PG
  JavaCommand --> Outbox[Transactional outbox]
  Outbox --> Consumers[Idempotent PostgreSQL consumers]
  Consumers --> Jobs[Scheduler and cache invalidation jobs]
  Jobs --> PG
  Next --> Redis[(Optional cache and distributed rate limits)]
  Next --> Media[Private S3-compatible media storage]
  JavaCommand --> MediaMeta[(Media metadata in PostgreSQL)]
  BFF --> AI[FastAPI isolated assistant]
  AI --> Corpus[(Approved publication-aware corpus)]
  AI --> Provider[Optional external model provider]
```

The target uses a Java modular monolith, not a set of independently deployed business microservices. PostgreSQL transactions own editorial state, audit history and outbox events. PostgreSQL-backed jobs and leases are sufficient for the current scale; a broker is not justified yet.

## Service responsibilities and data ownership

| Layer | Responsibility | Data authority |
|---|---|---|
| Java + Spring Boot | Organizations, publications, membership, permissions, article lifecycle, complete revisions, review/approval, schedule jobs, audit, media metadata, outbox, persistence | Sole writer and editorial source of truth after cutover |
| Next.js + TypeScript | Reader websites, studio UI, Server Components, GraphQL reader contract, REST BFF, search and discovery | No direct editorial writes after cutover; reads through Java |
| Python + FastAPI | Retrieval, summaries, categorization, recommendations and analysis | No CMS write access; no publish authority |
| PostgreSQL | Durable business records, job state, audit and outbox | Source of truth |
| Redis | Cache, rate limiting and ephemeral coordination where justified | Never the source of truth |

## Controlled persistence migration

1. **Preserve the existing app.** The current Prisma schema and migrations remain active while Java bootstrap is read-only.
2. **Adopt the legacy schema.** Flyway V1 creates the effective current schema on an empty database. A populated Prisma database must be explicitly baselined at version 1 only after backup, schema preflight and before/after reconciliation.
3. **Expand schema.** Add publication memberships, immutable complete revisions, publication pointers, optimistic concurrency, idempotency keys, timezone-aware scheduling, audit, durable job leases and transactional outbox.
4. **Implement Java parity.** Build API contracts, authorization and transaction rules against the legacy identifiers and content shape. Keep a single active writer; compare behavior with read-only tests rather than shadow writes.
5. **Cut over once.** Route all editorial commands and scheduled processing through Java; disable Prisma writes and Prisma migrations in the same controlled release.
6. **Retire legacy persistence.** Remove Prisma persistence only after migration reconciliation, security, failure recovery and end-to-end parity are independently verified.

See [ADR 0004](./decisions/0004-java-editorial-domain-ownership.md), [ADR 0005](./decisions/0005-flyway-adoption-of-prisma-schema.md) and the [database migration guide](./DATABASE_MIGRATION.md).

## Existing product capabilities to preserve

- THE EDIT and FORM homepages, article pages, category/tag lists, author pages and search.
- Editorial dashboard, article creation/editing, authenticated private preview and noindex metadata.
- Article version-history UI, contributors, taxonomy, media library and image galleries.
- GraphQL reader endpoint and REST CMS routes.
- Sitemap, robots policy, image alt text, image credit, gallery credits and content-rights guidance.
- Optional Python assistant with human review and no publish endpoint.

These are existing product behaviors, not proof of the target Java architecture. The present revision history is partial (headline, deck and body only); it is not a complete immutable revision of all publication-relevant metadata.

## Rendering and content delivery

- Reader routes use Next.js Server Components and server-side data access.
- Existing publication and article routes use five-minute revalidation; category, tag and author routes must be included in the eventual path-level invalidation contract.
- Public GraphQL resolvers explicitly request PUBLISHED articles. Reader routes, search, related stories, sitemap and caches require the same visibility invariant.
- The existing GraphQL implementation bounds request size, page size and search term length. Depth/complexity budgets and cursor pagination remain future security/API work.
- Cache invalidation is currently a global Redis key scan after the database operation, with failures logged and swallowed. It is not transactionally recoverable or publication-scoped. The target records invalidation events in the same PostgreSQL transaction as publication changes and consumes them idempotently.
- Article body rendering currently uses a small text block parser and React text nodes, rather than arbitrary HTML. A strict versioned content-block schema and validation limits remain required.

## Identity and authorization

Current behavior:
- Next.js uses an HTTP-only, SameSite=Lax session cookie, HS256 signature and eight-hour expiry.
- Database-backed password verification uses scrypt and timing-safe comparison.
- Cookie-authenticated mutations perform same-origin checks; login and assistant operations use rate limits.
- Roles are global AUTHOR/EDITOR/ADMIN and story ownership; there is no Organization/Publication membership model.
- The JWT is stateless and currently has no server-side revocation record.

Target behavior:
- Browser session remains a protected web-edge concern, but Java must authenticate a short-lived server-to-server request.
- Java derives the user, organization and publication permissions from trusted persisted membership, never client-supplied IDs/roles.
- Java authorizes every read and command by publication.
- Session revocation, token audience/expiry/replay protection, CSRF continuity and legacy scrypt hash compatibility are prerequisites for command cutover.

## Editorial consistency target

A publication references an exact approved immutable revision. A schedule references that same exact revision plus an IANA publication timezone and a UTC instant. Updating a published article creates a new draft revision; it does not mutate the live publication pointer. Optimistic concurrency prevents lost updates. Status transition, audit row and outbox event commit atomically.

These target guarantees are not yet implemented in the bootstrap. See [the security threat model](./SECURITY_THREAT_MODEL.md) and [operations runbook](./OPERATIONS_RUNBOOK.md).

## AI trust boundary

The existing FastAPI service is isolated from CMS writes and has a separate bearer-token boundary. Demo responses are deterministic. External processing requires server policy, authorized role and request-level consent. Retrieval uses a small fixed corpus and validates related source IDs against candidates. Free-text streaming is not the same as the structured schema/source-validation path. Human approval remains mandatory; the AI service cannot publish.

See [the AI governance case study](./AI_GOVERNANCE_CASE_STUDY.md) and [AI evaluation protocol](../services/ai/EVALUATION_PROTOCOL.md).

## Media and content rights

The current upload path supports JPEG, PNG and WebP with a five-megabyte cap, file-signature checks, generated filenames and metadata. Local/demo media can be stored on the filesystem; a configured S3 adapter exists. Full image decode/re-encode, tenant-scoped asset access and durable orphan cleanup are still required. Alt text, image credits and rights metadata must be captured in every complete revision, not only on the mutable article row.

## Observability and deployment

The existing app has health/liveness endpoints and Docker/Compose. The Render Free profile is a disposable local-JSON demo and is not a durable deployment. The Java service has an explicit operational bootstrap and Dockerfile; it is not yet included in the deployed application topology. Structured logs, metrics, tracing, worker observability, secret lifecycle, backup/restore and operational targets require further implementation and evidence.

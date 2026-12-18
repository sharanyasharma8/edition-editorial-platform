# EDITION architecture

Architecture target: one shared editorial platform with distinct publication identities.
Current release state: Next.js/Prisma remains the active application writer and reader. The Java/Spring Boot service and Flyway V1–V11 implementation are merged into `main`: create-draft, revision-save and workflow command endpoints; public immutable published-revision readers; opt-in scheduler/outbox workers; opt-in database-session revocation; and server-only Next.js BFF clients/adapters. The command clients are not wired into the live CMS routes, the Java reader flag remains off, and Java is not deployed as the active editorial owner.

## Product boundary

EDITION serves two publications from one shared platform:

- THE EDIT (`edit`) — fashion, beauty, culture and lifestyle.
- FORM (`form`) — architecture, interiors, art and design.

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
  Next -->|short-lived signed BFF token| Java[Spring Boot 4.2 private revision command]
  Java --> PG
```

This is a transition topology, not the final ownership model. Prisma remains the only active application writer and reader. Java now exposes private BFF-authenticated create, revision-save and workflow commands plus public immutable published-revision reader endpoints. The Next.js command and reader adapters derive identity or query scope server-side, but the live CMS routes do not call the command adapters and the public reader flag remains disabled. The opt-in Java workers are disabled by default. No editor command is dual-written.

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

1. Preserve the existing app. The current Prisma schema and migrations remain active while Java bootstrap is read-only.
2. Adopt the legacy schema. Flyway V1 creates the effective legacy Prisma schema on an empty database. A populated Prisma database must be explicitly baselined only after backup and schema preflight; V2–V11 are then applied as reviewed additive migrations.
3. Expand schema. V2–V11 add organization/publication membership, explicit author assignments, immutable revisions and frozen byline snapshots, workflow/read-projection separation, optimistic concurrency, idempotency keys, timezone-aware scheduling, audit, durable job leases, transactional outbox, service-token nonces, publication cache epochs and shared PostgreSQL rate-limit buckets and optional database-backed media byte storage. Clean-install and synthetic populated-fixture paths are CI-tested; no real database has been baselined.
4. Complete Java parity and validate the boundary. The core create/revision/review/publish/schedule/archive commands and immutable public reader exist and are CI-tested. Media/object lifecycle, contributor administration, taxonomy/publication settings, full CMS-route integration and real-data parity remain outstanding. Keep one active writer; compare behavior with read-only tests rather than shadow writes.
5. Cut over once. Route all editorial commands and scheduled processing through Java; disable Prisma writes and Prisma migrations in the same controlled release.
6. Retire legacy persistence. Remove Prisma persistence only after migration reconciliation, security, failure recovery and end-to-end parity are independently verified.

See ADR 0004 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/decisions/0004-java-editorial-domain-ownership.md), ADR 0005 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/decisions/0005-flyway-adoption-of-prisma-schema.md) and the database migration guide (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/DATABASE_MIGRATION.md).

## Existing product capabilities to preserve

- THE EDIT and FORM homepages, article pages, category/tag lists, author pages and search.
- Editorial dashboard, article creation/editing, authenticated private preview and noindex metadata.
- Article version-history UI, contributors, taxonomy, media library and image galleries.
- GraphQL reader endpoint and REST CMS routes.
- Sitemap, robots policy, image alt text, image credit, gallery credits and content-rights guidance.
- Optional Python assistant with human review and no publish endpoint.

These remain existing Next.js product behaviors; the merged Java foundation has not replaced their persistence or routes. Current Studio create/edit/publish, contributor, taxonomy and media routes remain on Prisma. The legacy `ArticleVersion` history is partial (headline, deck and body only). The new Java `ArticleRevision` model captures publication-relevant metadata, but the Next.js studio and reader APIs do not yet consume it.

## Rendering and content delivery

- Reader routes use Next.js Server Components and server-side data access.
- Existing publication and article routes use five-minute revalidation; category, tag and author routes must be included in the eventual path-level invalidation contract.
- Public GraphQL resolvers explicitly request PUBLISHED articles. Reader routes, search, related stories, sitemap and caches require the same visibility invariant.
- During the transition, legacy `Article.status` and article content columns remain the active Next.js/Prisma reader projection. V5 adds a separate `workflowStatus`. Java draft-save and workflow commands preserve the published pointer while the working revision changes. Java public list/detail endpoints now join the exact `publishedRevisionId` and return frozen revision/byline data; the Next.js Java reader adapter exists but remains disabled, so the deployed public reader has not cut over.
- The existing GraphQL implementation bounds request size, page size and search term length. Depth/complexity budgets and cursor pagination remain future security/API work.
- On the active Next.js/Prisma path, cache invalidation remains a global Redis key scan after the database operation, with failures logged and swallowed; it is not publication-scoped or transactionally recoverable. Java workflow commands now write invalidation events through the PostgreSQL transactional outbox, and the opt-in consumer advances a durable per-publication cache epoch idempotently. The active Next.js reader/cache path has not yet adopted that epoch as its sole invalidation cursor.
- Article body rendering currently uses a small text block parser and React text nodes, rather than arbitrary HTML. A strict versioned content-block schema and validation limits remain required.

## Identity and authorization

Current behavior:
- Next.js uses an HTTP-only, SameSite=Lax session cookie, HS256 signature and eight-hour expiry.
- Database-backed password verification uses scrypt and timing-safe comparison.
- Cookie-authenticated mutations perform same-origin checks; login and assistant operations use rate limits.
- The active Next.js model still uses global AUTHOR/EDITOR/ADMIN roles and legacy story ownership. Its default/Render Free session profile remains a stateless eight-hour JWT.
- V2 adds OrganizationMembership, PublicationMembership and UserSession; V3 adds explicit ArticleContributorAssignment; V6 requires assignments to reference a publication membership. The optional Next.js database-session path is now integrated behind `EDITION_SESSION_REVOCATION_ENABLED=true`; it requires `EDITION_USE_DB=true` and the Flyway `UserSession` table. When enabled, login creates a server-side session, authenticated lookups check it, logout revokes it and same-user re-login replaces the prior session. It is disabled by default; sliding-expiry refresh and periodic background rotation are not implemented.
- Java create-draft, revision-save and workflow commands derive the actor from a short-lived HS256 BFF token and recheck active organization/publication membership and author assignment in PostgreSQL. The server-only Next.js clients exist, but current CMS browser routes are not wired to call them.

Target behavior:
- Browser session remains a protected web-edge concern, but Java must authenticate a short-lived server-to-server request.
- Java derives the user, organization and publication permissions from trusted persisted membership, never client-supplied IDs/roles.
- Java authorizes every read and command by publication.
- Session revocation, CSRF continuity and legacy scrypt hash compatibility remain prerequisites for command cutover. The private Java service-token audience/expiry/replay boundary is implemented and CI-tested.

## Editorial consistency target

The V2 schema has exact current, approved, scheduled and published revision pointers; full immutable ArticleRevision rows; workflow approval provenance; optimistic aggregate versions; scheduled-job leases; append-only audit; transactional outbox and idempotency records. The Java pure workflow policy requires exact current-revision approval for publishing/scheduling and scheduler identity for a due publication. The timezone resolver rejects daylight-saving gaps and requires an explicit offset for overlaps.

The Java command layer includes transactional create-draft, immutable revision-save and database-backed workflow commands for submit/review, request changes, approve/reject, publish, schedule/cancel, unpublish and archive/restore. Commands enforce publication membership/assignment, aggregate versions, idempotency, audit/outbox writes and exact-revision human approval for publication/scheduling. Opt-in PostgreSQL scheduler and outbox/cache-epoch workers are implemented and CI-tested, but default to disabled and are not deployed in the Render Free topology. Public Java reader endpoints return the exact immutable `publishedRevisionId`; the Next.js reader adapter remains disabled. Server-only BFF clients exist, but live CMS routes still use Prisma and are not wired to those clients. See the security threat model (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/SECURITY_THREAT_MODEL.md) and operations runbook (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/OPERATIONS_RUNBOOK.md).

## AI trust boundary

The existing FastAPI service is isolated from CMS writes and has a separate bearer-token boundary. Demo responses are deterministic. External processing requires server policy, authorized role and request-level consent. Retrieval uses a small fixed corpus and validates related source IDs against candidates. Free-text streaming is not the same as the structured schema/source-validation path. Human approval remains mandatory; the AI service cannot publish.

See the AI governance case study (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/AI_GOVERNANCE_CASE_STUDY.md) and AI evaluation protocol (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/EVALUATION_PROTOCOL.md).

## Media and content rights

The current Next.js upload path supports JPEG, PNG and WebP with a five-megabyte cap, file-signature checks, generated filenames and metadata. Local/demo media can be stored on the filesystem; a configured S3 adapter exists. V2 snapshots hero and gallery alt text/credits in ArticleRevision and V3/V6 provide a publication-scoped assignment foundation, but Java media commands, tenant-scoped asset access, full image decode/re-encode and durable orphan cleanup are not implemented.

## Observability and deployment

The existing app has health/liveness endpoints and Docker/Compose. The Render Free profile is a disposable local-JSON demo and is not a durable deployment. The Java service has an explicit operational bootstrap and Dockerfile; it is not yet included in the deployed application topology. Structured logs, metrics, tracing, worker observability, secret lifecycle, backup/restore and operational targets require further implementation and evidence.

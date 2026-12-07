# EDITION security threat model

**Status:** engineering threat model; not a penetration-test report or security certification.

## Assets and trust boundaries

| Asset | Security objective |
|---|---|
| User credentials and sessions | Prevent credential disclosure, session theft and unauthorized replay |
| Organizations, publications and memberships | Enforce tenant and publication isolation |
| Drafts, revisions and review decisions | Prevent unauthorized read, modification, approval or publication |
| Published editorial content | Preserve integrity, attribution and predictable reader delivery |
| Media files and rights metadata | Prevent malicious uploads, path traversal and loss of alt text/credits |
| AI request text and retrieved sources | Prevent unauthorized external processing, source forgery and prompt-injection abuse |
| Audit, scheduler and outbox records | Preserve traceability and recoverability without duplicate publication |

Trust boundaries are the public reader browser, authenticated editor browser, Next.js BFF, Java editorial API, PostgreSQL, Redis, object storage and the isolated Python assistant/provider boundary. Client payloads, forwarded headers, model output and uploaded file metadata are untrusted.

## Existing controls observed in the code

| Threat | Existing control | Limitation |
|---|---|---|
| Draft leakage through GraphQL | Reader resolvers explicitly request `PUBLISHED`; GraphQL arguments and request size are bounded | No cursor pagination, persisted-query policy or database query-cost budget; cache invalidation currently uses a broad key scan |
| Cross-origin CMS mutation | Next.js mutation routes compare request Origin with canonical site origin; private Java revision command uses signed BFF service authentication | BFF helper is not wired into current CMS routes; preserve origin/CSRF checks at the BFF when connecting it |
| Credential guessing | Login route rate limits; Redis failure is fail-closed in production except the explicit demo profile | The Render Free demo uses in-memory limits. Optional database-backed session revocation is implemented behind `EDITION_SESSION_REVOCATION_ENABLED`, but is off by default and requires `EDITION_USE_DB=true` plus Flyway `UserSession` adoption |
| Session cookie theft | HTTP-only, SameSite=Lax and production Secure cookie; eight-hour JWT expiry; optional server-side session lookup/revocation path | With revocation disabled, the session remains stateless until expiry; the default Render Free profile does not use the database-backed session store |
| Author IDOR | Existing Next.js handlers have legacy ownership checks; Java create-draft, revision-save and workflow commands check active organization/publication membership and explicit author assignment in PostgreSQL | The stronger publication-scoped checks cover the implemented Java command endpoints, but the active Next.js CMS paths and media/contributor/taxonomy operations have not been migrated to this authorization model |
| XSS in article body | A small block parser emits React text nodes rather than arbitrary HTML | The parser is permissive and has no explicit length/block-depth contract; any future rich-text/HTML support requires strict schema validation and sanitization |
| Malicious upload | JPEG/PNG/WebP allow-list, size cap, file-signature check, generated UUID filenames and rollback attempts | No malware scan, full image decode/re-encode, per-publication media ACL or orphan reconciler |
| AI external processing | Operator flag, editor/admin role gate, request-level consent and authenticated sidecar request | Consent is transient; no durable receipt/policy version; free-text stream does not use the structured package schema; prompt-injection evaluation is incomplete |
| Secret exposure | Secrets are environment-configured; health responses avoid environment values | Logging and telemetry redaction need explicit tests and central policy |
| Cache poisoning or stale draft | Published-only GraphQL resolver; Java publication workflow writes transactional outbox events and the opt-in consumer advances durable publication cache epochs | The active Next.js/Prisma reader still uses its existing broad Redis invalidation path; downstream reader/cache consumers have not yet adopted the Java epoch as the sole invalidation cursor |

## Required controls before Java command cutover

1. **Identity:** keep the private Java service token restricted to trusted BFF calls. The verifier checks HS256, exact issuer/audience/scope, subject, issue time, expiry and a one-use JTI in PostgreSQL; it never accepts browser-supplied identity/role. The optional Next.js database-session issuance, per-request validation, same-user re-login replacement and logout revocation path is implemented, but must be enabled and verified on the real Flyway-adopted database before cutover. It requires `EDITION_USE_DB=true` and `EDITION_SESSION_REVOCATION_ENABLED=true`; sliding-expiry refresh and periodic rotation are not implemented. Preserve the existing scrypt password path.
2. **Tenant authorization:** derive effective organization/publication permissions from persisted membership records on every command. Include cross-publication IDOR tests for article, revision, media, taxonomy and contributor IDs.
3. **Workflow integrity:** the Java workflow commands now enforce submit/review, request-changes, approve/reject, publish/schedule/cancel, unpublish and archive/restore transitions. Publishing and scheduling require explicit approval of the exact current immutable revision; actor, decision, aggregate version, audit and outbox are persisted transactionally. Complete end-to-end integration through the active CMS routes remains a cutover gate.
4. **Concurrency:** require an expected article/aggregate version, use optimistic locking, and return a stable conflict error code rather than overwriting concurrent edits.
5. **CSRF and service authentication:** retain same-origin/CSRF checks for cookie-authenticated browser requests. The Next-to-Java revision path now uses a short-lived HS256 service token with issuer/audience/scope, expiry and PostgreSQL JTI replay protection. Extend the reviewed service identity pattern to future worker and command interfaces without allowing browser access to internal endpoints.
6. **Content:** validate a strict block schema, bound body size and block count, render only safe text/known block types, and never enable arbitrary HTML without a reviewed sanitization policy.
7. **Media:** verify file signatures, fully decode and re-encode images, constrain dimensions and decompression cost, scan where appropriate, enforce tenant-scoped reads, preserve per-asset alt text/credits and run orphan cleanup.
8. **GraphQL:** enforce depth, complexity, timeouts, pagination and field-level public allow-lists. Test draft leakage via direct query, caching, search, sitemap and related content.
9. **Abuse controls:** trust forwarded client addresses only from explicitly configured ingress proxies; test spoofed X-Forwarded-For, Redis outage and fixed-window/key bypass behavior.
10. **Privacy:** redact authorization headers, cookies, password hashes, email addresses and draft bodies from logs, traces and exception payloads.
11. **AI:** separate user consent from server permission; minimize and bound transmitted text; identify provider/model/purpose; keep an auditable consent receipt; evaluate prompt injection, source poisoning, unsupported claims and external-provider failure. The AI service must remain unable to publish.
12. **Operational controls:** secrets rotation, dependency/container scanning, backup/restore tests, schema-change reviews and incident response runbooks.

## Verification matrix

The merged Java/PostgreSQL CI verifies create-draft, immutable revision-save, workflow transitions, scheduler/outbox consumers, reader endpoints, V1–V9 clean and synthetic populated migrations, database-session behavior, service-token claims and replay rejection. The following broader production-path and security test suites are still required; their completion must not be inferred from the Java integration tests:

- cross-publication article/revision/media IDOR;
- author/editor/administrator authorization by publication membership;
- unauthorized approval, scheduling and publishing;
- session fixation, revoked token, expired token and audience mismatch;
- CSRF, reflected/stored XSS and malformed editorial block payload;
- content-type spoofing, decompression bomb, invalid image bytes and upload rollback/orphan cleanup;
- path traversal and access to unowned media;
- GraphQL depth/complexity/resource exhaustion and published-only cache leakage;
- spoofed proxy headers, shared rate-limit correctness and Redis outage;
- log redaction and secret scans;
- AI prompt injection, corpus source forgery, cross-publication retrieval and external-processing consent enforcement.

## Current verdict

The repository has useful and CI-verified safeguards, but it is not yet a production security posture. The Java create/revision/workflow commands, immutable public reader, opt-in scheduler/outbox consumers and optional database-session revocation are implemented; they are not yet the active deployed application paths. The material remaining gaps are a real-data migration/reconciliation and recovery rehearsal, durable Java deployment and monitoring, wiring the BFF clients into all required CMS paths, Java parity for media/contributor/taxonomy operations, public reader/cache adoption, broader file scanning and independent security/abuse testing. The Render Free demo remains on Next.js/Prisma and stateless demo sessions.


## Private BFF-to-Java service authentication

The internal Java command path verifies an HS256 JWT with exact issuer (`edition-next-bff`), audience (`edition-editorial-api`), scope (`editorial:write`), subject, issue time and expiry. Lifetime is capped at 60 seconds and the `jti` must be unique in PostgreSQL. The filter applies only to `/internal/v1/**`; health/liveness endpoints remain separate. Missing service-key configuration returns 503, and invalid/expired/replayed tokens fail closed.

The server-only Next.js clients call `getSession()` and derive the token subject; they never accept identity or role from browser parameters. Java separately checks active organization membership, publication membership and article contributor assignment for every create/revision/workflow command. The current CMS routes still use Prisma and remain unchanged until a single-writer cutover.

The browser cookie remains HTTP-only, SameSite=Lax, Secure in production and eight hours in the current configuration. The optional database-backed session path is now integrated: it stores a random session ID in `UserSession`, checks the row on each authenticated lookup, revokes it on logout and replaces the previous session on same-user re-login. It requires `EDITION_USE_DB=true` and `EDITION_SESSION_REVOCATION_ENABLED=true` after V2 adoption, and remains disabled by default; the Render Free demo stays stateless. Sliding-expiry refresh and periodic background rotation are not implemented. Preserve scrypt password-hash compatibility and same-origin/CSRF checks in the BFF.

## Historical pre-PR #5 implementation verification (7 December 2026)

On source head `687c4ff1e5711d3d6157042ac16ae15c66086024`:
- Java/PostgreSQL CI passed 55 tests with zero failures/errors/skips; V1–V7 clean install and synthetic populated-schema upgrade passed.
- Full application CI passed all seven jobs, including 9/9 PostgreSQL Playwright tests, Compose editor-login and published-only GraphQL checks, Storybook, AI contracts, Render Blueprint validation and Lighthouse lab audits.
- Lighthouse was a desktop lab run, not a field-performance measurement.
- These tests do not replace a penetration test, independent security review, real database migration rehearsal or production cutover review.

At this historical pre-PR #5 snapshot, the private Java revision-save endpoint and BFF helper existed, but current CMS routes did not invoke them. The broader create/workflow command, worker, immutable reader and optional session-revocation implementation was subsequently merged in PR #5; Prisma remains the only active product writer and reader in the deployed application.


## Current implementation verification after PR #5

[Java/PostgreSQL CI run 47852186761](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186761) passed the PostgreSQL-enabled phase with **83 tests, zero failures, zero errors and zero skips**. It covers create-draft, immutable revision-save, workflow transitions, scheduler/outbox behavior, immutable reader queries, V1–V9 migrations, BFF-token replay protection and database-session behavior.

[Latest main-branch CI run 47859601859](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47859601859) passed **8/8 jobs**, including the web production build, Docker Compose, PostgreSQL browser E2E (**9/9**), AI checks, Render Blueprint and live public health/route smoke. These results are CI evidence using disposable databases. They do not replace real-data reconciliation, a Java production deployment, authenticated live Studio verification, backup/restore rehearsal or independent security review.

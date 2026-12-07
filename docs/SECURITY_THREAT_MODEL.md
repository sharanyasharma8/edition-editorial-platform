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
| Credential guessing | Login route rate limits; Redis failure is fail-closed in production except the explicit demo profile | Current demo profile uses in-memory limits; legacy sessions are stateless and lack a server-side revocation store |
| Session cookie theft | HTTP-only, SameSite=Lax and production Secure cookie; eight-hour JWT expiry | No server-side token revocation/jti check; identity and roles are embedded in the signed token |
| Author IDOR | Existing Next.js handlers have legacy ownership checks; the Java draft-revision command checks active organization/publication membership and explicit article assignments | The stronger checks currently cover the one Java draft-save command only; the active Next.js CMS paths and remaining Java commands have not been migrated to this authorization model |
| XSS in article body | A small block parser emits React text nodes rather than arbitrary HTML | The parser is permissive and has no explicit length/block-depth contract; any future rich-text/HTML support requires strict schema validation and sanitization |
| Malicious upload | JPEG/PNG/WebP allow-list, size cap, file-signature check, generated UUID filenames and rollback attempts | No malware scan, full image decode/re-encode, per-publication media ACL or orphan reconciler |
| AI external processing | Operator flag, editor/admin role gate, request-level consent and authenticated sidecar request | Consent is transient; no durable receipt/policy version; free-text stream does not use the structured package schema; prompt-injection evaluation is incomplete |
| Secret exposure | Secrets are environment-configured; health responses avoid environment values | Logging and telemetry redaction need explicit tests and central policy |
| Cache poisoning or stale draft | Published-only GraphQL resolver; cache errors fall back to origin reads | Global invalidation is not publication-scoped and is not transactionally recoverable through an outbox |

## Required controls before Java command cutover

1. **Identity:** keep the private Java service token restricted to trusted BFF calls. The implemented verifier checks HS256, exact issuer/audience/scope, subject, issue time, expiry and a one-use JTI in PostgreSQL; it never accepts browser-supplied identity/role. Preserve the existing scrypt password path. Still integrate server-side session issuance, revocation, expiry, rotation and logout before cutover.
2. **Tenant authorization:** derive effective organization/publication permissions from persisted membership records on every command. Include cross-publication IDOR tests for article, revision, media, taxonomy and contributor IDs.
3. **Workflow integrity:** enforce transitions in Java; require an exact approved immutable revision for publication and scheduling; store transition actor, reason, aggregate version and timestamp in an audit transaction.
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

The current CI verifies the implemented revision-command and service-token slice (including cross-publication article IDOR, author assignment, optimistic concurrency, idempotency, token expiry/claims and replay rejection). The following broader test suites are still required; their completion must not be inferred from those narrower tests:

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

The repository has useful prototype safeguards, but it is not yet a production security posture. The most material remaining gaps are migration of all active paths to tenant-scoped authorization, revocable browser sessions, complete workflow command parity, durable scheduler/outbox/cache processing, reader migration, complete file scanning and broader abuse/security tests. The draft-revision command has its own verified authorization, concurrency, idempotency, immutable-revision and audit/outbox controls, but those guarantees do not yet cover the whole active product.


## Private BFF-to-Java service authentication

The internal Java command path verifies an HS256 JWT with exact issuer (`edition-next-bff`), audience (`edition-editorial-api`), scope (`editorial:write`), subject, issue time and expiry. Lifetime is capped at 60 seconds and the `jti` must be unique in PostgreSQL. The filter applies only to `/internal/v1/**`; health/liveness endpoints remain separate. Missing service-key configuration returns 503, and invalid/expired/replayed tokens fail closed.

The Next.js helper is server-only and calls `getSession()` to derive the token subject. It never accepts user identity or role from browser parameters. Java separately checks active organization membership, publication membership and article contributor assignment for every command. The current CMS routes still use Prisma and remain unchanged until the single-writer cutover.

The existing browser session cookie continues to use HTTP-only, SameSite=Lax, Secure-in-production and an eight-hour JWT expiry. That legacy cookie is still stateless and does not yet have server-side revocation. The V2 `UserSession` table is a foundation only; session issuance, jti persistence, rotation and logout revocation must be integrated and tested before cutover. Preserve scrypt password-hash compatibility and existing same-origin/CSRF checks in the BFF.

## Current implementation verification (7 December 2026)

On source head `687c4ff1e5711d3d6157042ac16ae15c66086024`:
- Java/PostgreSQL CI passed 55 tests with zero failures/errors/skips; V1–V7 clean install and synthetic populated-schema upgrade passed.
- Full application CI passed all seven jobs, including 9/9 PostgreSQL Playwright tests, Compose editor-login and published-only GraphQL checks, Storybook, AI contracts, Render Blueprint validation and Lighthouse lab audits.
- Lighthouse was a desktop lab run, not a field-performance measurement.
- These tests do not replace a penetration test, independent security review, real database migration rehearsal or production cutover review.

The private Java revision-save endpoint and BFF helper exist, but current CMS routes do not invoke them. Prisma remains the only active product writer.

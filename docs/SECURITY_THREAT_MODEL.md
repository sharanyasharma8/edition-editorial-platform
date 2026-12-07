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
| Cross-origin CMS mutation | Next.js mutation routes compare request Origin with canonical site origin | Current Java API has no authenticated command endpoints; CSRF protection must be preserved at the BFF after delegation |
| Credential guessing | Login route rate limits; Redis failure is fail-closed in production except the explicit demo profile | Current demo profile uses in-memory limits; legacy sessions are stateless and lack a server-side revocation store |
| Session cookie theft | HTTP-only, SameSite=Lax and production Secure cookie; eight-hour JWT expiry | No server-side token revocation/jti check; identity and roles are embedded in the signed token |
| Author IDOR | Some CMS handlers verify story assignment by comparing author identity | Permissions are global roles and article assignment, not organization/publication-scoped memberships; editors are not scoped to a publication |
| XSS in article body | A small block parser emits React text nodes rather than arbitrary HTML | The parser is permissive and has no explicit length/block-depth contract; any future rich-text/HTML support requires strict schema validation and sanitization |
| Malicious upload | JPEG/PNG/WebP allow-list, size cap, file-signature check, generated UUID filenames and rollback attempts | No malware scan, full image decode/re-encode, per-publication media ACL or orphan reconciler |
| AI external processing | Operator flag, editor/admin role gate, request-level consent and authenticated sidecar request | Consent is transient; no durable receipt/policy version; free-text stream does not use the structured package schema; prompt-injection evaluation is incomplete |
| Secret exposure | Secrets are environment-configured; health responses avoid environment values | Logging and telemetry redaction need explicit tests and central policy |
| Cache poisoning or stale draft | Published-only GraphQL resolver; cache errors fall back to origin reads | Global invalidation is not publication-scoped and is not transactionally recoverable through an outbox |

## Required controls before Java command cutover

1. **Identity:** use a trusted authenticated principal from a verified short-lived service request. Ignore client-supplied user IDs, roles and publication IDs as authority. Preserve the existing scrypt password-hash verification path during credential migration. Add server-side session revocation, token ID, expiry and rotation semantics.
2. **Tenant authorization:** derive effective organization/publication permissions from persisted membership records on every command. Include cross-publication IDOR tests for article, revision, media, taxonomy and contributor IDs.
3. **Workflow integrity:** enforce transitions in Java; require an exact approved immutable revision for publication and scheduling; store transition actor, reason, aggregate version and timestamp in an audit transaction.
4. **Concurrency:** require an expected article/aggregate version, use optimistic locking, and return a stable conflict error code rather than overwriting concurrent edits.
5. **CSRF and service authentication:** retain same-origin/CSRF checks for cookie-authenticated browser requests. Authenticate Next-to-Java and Java-to-worker requests with short-lived signed or mTLS-bound service credentials; use audience, expiry, issuer and replay protections.
6. **Content:** validate a strict block schema, bound body size and block count, render only safe text/known block types, and never enable arbitrary HTML without a reviewed sanitization policy.
7. **Media:** verify file signatures, fully decode and re-encode images, constrain dimensions and decompression cost, scan where appropriate, enforce tenant-scoped reads, preserve per-asset alt text/credits and run orphan cleanup.
8. **GraphQL:** enforce depth, complexity, timeouts, pagination and field-level public allow-lists. Test draft leakage via direct query, caching, search, sitemap and related content.
9. **Abuse controls:** trust forwarded client addresses only from explicitly configured ingress proxies; test spoofed X-Forwarded-For, Redis outage and fixed-window/key bypass behavior.
10. **Privacy:** redact authorization headers, cookies, password hashes, email addresses and draft bodies from logs, traces and exception payloads.
11. **AI:** separate user consent from server permission; minimize and bound transmitted text; identify provider/model/purpose; keep an auditable consent receipt; evaluate prompt injection, source poisoning, unsupported claims and external-provider failure. The AI service must remain unable to publish.
12. **Operational controls:** secrets rotation, dependency/container scanning, backup/restore tests, schema-change reviews and incident response runbooks.

## Verification matrix

The following test suites are required but are not represented as completed by this document:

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

The repository has useful prototype safeguards, but it is not yet a production security posture. The most material gaps are tenant-level authorization, revocable sessions, full revision integrity, concurrency controls, durable audit/outbox processing, scoped cache invalidation, complete file scanning and broader abuse/security tests.


## Private BFF-to-Java service authentication

The internal Java command path verifies an HS256 JWT with exact issuer (`edition-next-bff`), audience (`edition-editorial-api`), scope (`editorial:write`), subject, issue time and expiry. Lifetime is capped at 60 seconds and the `jti` must be unique in PostgreSQL. The filter applies only to `/internal/v1/**`; health/liveness endpoints remain separate. Missing service-key configuration returns 503, and invalid/expired/replayed tokens fail closed.

The Next.js helper is server-only and calls `getSession()` to derive the token subject. It never accepts user identity or role from browser parameters. Java separately checks active organization membership, publication membership and article contributor assignment for every command. The current CMS routes still use Prisma and remain unchanged until the single-writer cutover.

The existing browser session cookie continues to use HTTP-only, SameSite=Lax, Secure-in-production and an eight-hour JWT expiry. That legacy cookie is still stateless and does not yet have server-side revocation. The V2 `UserSession` table is a foundation only; session issuance, jti persistence, rotation and logout revocation must be integrated and tested before cutover. Preserve scrypt password-hash compatibility and existing same-origin/CSRF checks in the BFF.

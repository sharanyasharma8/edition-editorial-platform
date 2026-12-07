# EDITION QA status

**Snapshot date:** 1 December 2026  
**Release branch:** `deploy/edition-production-readiness`  
**Pull request:** [#3 — Prepare EDITION for Render Free](https://github.com/sharanyasharma8/edition-editorial-platform/pull/3)

## Render deployment profile

The release branch targets one Render Free web service in Singapore. The root `render.yaml` creates no database, Redis-compatible Key Value store, AI sidecar, worker, cron job, or persistent disk. The app uses local JSON demo storage and deterministic AI responses.

The current CI workflow validates the Blueprint and retains the existing app, browser, Compose, Storybook, Lighthouse, and AI checks. Check the PR's latest GitHub Actions run for the exact commit-level status; the earlier pre-Render baseline below is historical evidence, not proof that the new deployment branch has passed.

## Historical verified baseline

GitHub Actions run [#46646464750](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/46646464750) passed all seven jobs on commit `706e3dc8a6bf318955a81677d4f7aa5a3ce3f1e8`, before the Render-specific deployment changes:

| Check | Historical result | Evidence |
|---|---|---|
| Web quality and production build | **PASS** | Prisma generation/validation, TypeScript, ESLint, unit tests/coverage and Next.js production build passed. |
| AI service contract and evaluation | **PASS** | FastAPI contract tests and deterministic evaluation passed; this is not a live-provider quality or factuality certification. |
| Storybook production build | **PASS** | Production Storybook build completed. |
| Docker Compose integration smoke | **PASS** | Compose services started; readiness, seeded editor login and published-only GraphQL checks passed. |
| Terraform format and validation | **PASS — removed from this deployment target** | The former AWS Terraform stack was validated on the historical baseline, then removed from the Render-target branch. |
| Browser E2E against PostgreSQL | **PASS — 9/9** | PostgreSQL migrations/seeding, repeat-seed password preservation, and all nine Playwright tests passed. |
| Lighthouse lab measurements | **PASS** | Twelve desktop samples across four reader routes: Performance 98–100, Accessibility 98–100, Best Practices 100 and SEO 100. |

Lighthouse artifact: [JSON and HTML reports](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/46646464750/artifacts/15488466388). These are desktop lab measurements, not field Core Web Vitals or formal WCAG 2.2 AA certification.

## Render-specific implementation checks

- `render.yaml` defines exactly one `type: web`, Node runtime service, Free plan, Singapore region, and `/api/health` health check.
- The build command runs the production Next.js build and copies `.next/static` and `public` into the standalone server output.
- The start command runs the standalone Next.js server; no Docker image or AWS infrastructure is required.
- Render supplies the public URL through `RENDER_EXTERNAL_URL`, which is mapped to `NEXT_PUBLIC_SITE_URL`.
- Render generates `SESSION_SECRET`; editor and author demo passwords are supplied privately through Blueprint sync prompts.
- Production authentication no longer falls back to repository example passwords when demo credentials are missing.
- `RENDER_FREE_DEMO=true` lets the health endpoint report the intentionally absent database, Redis, and FastAPI sidecar as skipped dependencies. A configured dependency that fails still fails readiness.
- The AI UI remains in deterministic demo mode and makes no external AI calls.

## Deployment status

**Deployed and owner-verified on Render Free.** Public URL: [https://edition-editorial-platform.onrender.com](https://edition-editorial-platform.onrender.com).

Evidence supplied by the project owner on 1 December 2026:

- The Render dashboard showed the service as **Live**, with the deployment at commit `254396c` (the CI-verified code commit below).
- Opening `/api/health` in the browser returned JSON with `"status":"ok"`, `"service":"edition-web"`, and `"profile":"render-free-demo"`.
- The response listed `"web":true` in `checks` and included `database`, `redis`, and `ai-service` in `skippedDependencies`. The skipped list is the important qualification: those optional services are intentionally not deployed by the Free Blueprint; the aggregate true flags must not be read as proof that PostgreSQL, Redis, or the AI sidecar are running.

This verifies that Render reports the web service Live and the app's health endpoint responds. The homepage/article experience, sign-in, role permissions, CMS writes, media uploads, and AI helper still need manual browser smoke tests. The assistant's web retrieval could not independently fetch the Render hostname, so the health verification in this log is grounded in the owner's screenshots rather than a separate remote probe.

Follow [the Render deployment runbook](./RENDER_DEPLOYMENT.md) for the expected one-service Free configuration and remaining smoke tests. Do not add a Free Postgres database for long-term data because Render Free Postgres expires after 30 days.

## Known limitations of the Render Free profile

- Free web services sleep after 15 minutes without inbound traffic and take about a minute to wake.
- Render provides 750 Free instance hours per workspace each calendar month. This Blueprint creates one web service.
- The service has an ephemeral filesystem. Local JSON CMS edits, article versions, media uploads and manifests can disappear after spin-down, restart or redeploy.
- No durable PostgreSQL, Redis, persistent disk, worker, or scheduled-publishing job is deployed. Scheduled stories do not publish automatically.
- Rate limiting is process-local in this single-instance demo and resets when the service restarts.
- This profile is suitable for a portfolio preview, not production editorial data or customer accounts.

## Remaining checks after Render deployment

1. Confirm the Blueprint creates only the single Free web service in Singapore and that no billable resource was added.
2. Verify `/api/health` returns HTTP 200 and identifies `render-free-demo`.
3. Verify THE EDIT and FORM routes, article pages, static assets, metadata and responsive layout.
4. Test Studio login with the private demo credentials, author/editor role boundaries, same-origin mutations and logout.
5. Test the deterministic AI helper and media upload flow, remembering that file and CMS writes are temporary.
6. Leave the service idle for longer than 15 minutes and confirm it wakes successfully. Treat any local file changes as disposable.
7. Complete manual keyboard, focus, screen-reader, zoom/reflow, security/privacy, and content-rights reviews before sharing the demo publicly.

## Reproduction commands

```bash
npm ci
npx prisma generate
npx prisma validate
npm run typecheck
npm run lint
npm run test:coverage
npm run build
npm run build-storybook
npx playwright install --with-deps chromium
npm run test:e2e
npm run lighthouse

# Render Blueprint syntax and free-service boundary
ruby -ryaml -e 'config = YAML.safe_load_file("render.yaml"); puts config.fetch("services").length'

# FastAPI service contract/evaluation checks (optional local service)
cd services/ai
pytest -q
python evaluate.py
```


## Edition 2.0 migration and verification status — 7 December 2026

**Working branch:** `architecture/edition-2.0-foundation`  
**Draft PR:** [#4 — Java/Flyway migration foundation](https://github.com/sharanyasharma8/edition-editorial-platform/pull/4)  
**PR base:** `deploy/edition-production-readiness` (stacked; not a main-branch release)  
**Latest Java/source test head:** `71e441fceac56a170ad37793464e430574a48da9`  
**Documentation branch head after this QA edit:** advances on the same branch.  
**Latest-head status:** verification is pending; earlier passing runs predate the service-authentication, V7 and production demo-auth changes.

### What is implemented

| Area | Status | Evidence / boundary |
|---|---|---|
| Existing product preservation | **PRESERVED IN THE ACTIVE APP** | THE EDIT and FORM continue to use the existing Next.js reader/studio, GraphQL, REST, search, taxonomy, media, galleries, revisions, previews, sitemap and robots code. No reader route or editorial UI was replaced by the Java work. |
| Spring Boot 4.2 / Java 21 service | **IMPLEMENTED — EARLIER CI VERIFIED** | Maven module, operational endpoints, Actuator probes, PostgreSQL JDBC/Flyway and non-root Dockerfile. The service is not deployed as the active writer. |
| Flyway V1–V7 | **IMPLEMENTED — EARLIER POSTGRES CI VERIFIED THROUGH V6; V7 CURRENT-HEAD RUN PENDING** | V1 matches the effective six-table legacy schema; V2 adds organizations, membership, immutable revisions, approval provenance, jobs, outbox, audit and idempotency; V3 adds explicit article-to-user assignments; V4 defers revision-pointer FKs; V5 separates editorial workflow state from the legacy reader projection; V6 binds assignments to publication membership; V7 adds one-time service-token nonce storage. |
| Clean PostgreSQL installation | **IMPLEMENTED; CURRENT-HEAD RECHECK PENDING** | PostgreSQL integration test asserts the clean Flyway schema, TEXT legacy IDs, revision pointers, tenant tables, time zone and migration history. An earlier PostgreSQL run passed V1–V6. |
| Populated-schema upgrade fixture | **IMPLEMENTED; CURRENT-HEAD RECHECK PENDING** | Synthetic isolated PostgreSQL schema with retained publication/user/author/article/partial-history/media IDs and content; validates baseline revision snapshots, labelled legacy approval provenance, timezone-unconfirmed legacy schedules, no invented author membership/assignment, no auto-created schedule job, append-only history and upgrade through V7. This is not a real production database migration. |
| Data reconciliation | **IMPLEMENTED — NOT RUN AGAINST REAL DATA** | Counts and SHA-256 digests for six legacy entities plus relationship/media reference checks, read inside a PostgreSQL Repeatable Read transaction. No real source database snapshot, before/after report or checksum comparison is available. |
| Java revision-save transaction | **IMPLEMENTED — EARLIER POSTGRES INTEGRATION TESTED** | Ten scenarios cover complete immutable revision persistence, preserved published reader projection, idempotency/replay and key reuse, authorization recheck, optimistic locking, explicit Author assignment, cross-publication IDOR rejection, slug uniqueness, schedule cancellation and transactional audit/outbox. It is a single command path, not complete editorial parity. |
| Workflow state policy | **IMPLEMENTED — UNIT TESTED AT PRIOR HEAD** | Eighteen tests cover role/ownership, exact revision approval, publish/schedule, preserving a prior live pointer, unpublish/archive/restore and worker-only scheduled publication. |
| Timezone/DST handling | **IMPLEMENTED — UNIT TESTED AT PRIOR HEAD** | Seven tests cover UTC instant resolution, spring-forward gaps, autumn overlaps requiring an explicit offset, invalid offsets and invalid zones. |
| Content validation | **IMPLEMENTED — UNIT TESTED AT PRIOR HEAD** | Six tests cover supported paragraph/heading/quote format, raw HTML rejection, safe image references, alt text/credits, gallery bounds and scalar SEO metadata. |
| BFF-to-Java service authentication | **IMPLEMENTED — LATEST CI PENDING** | Java validates HS256 signature, issuer, audience, scope, subject, issue/expiry and one-use JTI; PostgreSQL nonce storage rejects replay. Internal filter is limited to `/internal/v1/**`. Missing key fails closed. |
| Private Java revision endpoint | **IMPLEMENTED — LATEST CI PENDING** | Signed-token-only `POST /internal/v1/publications/{publicationId}/articles/{articleId}/revisions`; actor comes from the signed subject, organization is loaded from publication, membership/assignment are rechecked in PostgreSQL. |
| Next.js server-only BFF client | **IMPLEMENTED — WEB CI PENDING** | `src/lib/java-editorial-client.ts` derives identity from the existing verified HTTP-only session, signs a 45-second service token, refuses insecure non-local HTTP, uses `no-store`, disables redirects and times out. It is not yet called by existing CMS routes. |
| OpenAPI and TypeScript generation | **IMPLEMENTED — WEB CI PENDING** | OpenAPI 3.1 documents the internal revision contract and stable error envelope. `openapi-typescript` generation runs before dev, typecheck and build; generated declarations are ignored build artifacts. |
| Production demo authentication | **IMPLEMENTED — LATEST WEB/RENDER CI PENDING** | Demo identities are allowed only outside production. The Render Free Blueprint no longer configures demo credentials or an auth bypass; its profile is reader-facing only. The database-backed path remains required for production CMS login. |
| Session revocation | **SCHEMA ONLY — NOT INTEGRATED** | `UserSession` table exists, but the legacy eight-hour stateless Next.js session cookie, logout and password lifecycle are not yet backed by revocable server-side session IDs. Legacy scrypt password verification is still on the Next.js DB path. |
| Complete workflow command parity | **NOT IMPLEMENTED** | Java currently has draft revision save and pure workflow policy. Java-backed create, submit/review, approve/reject, publish, schedule, cancel, unpublish and archive transactions are not all implemented. |
| Scheduler, outbox and cache consumers | **SCHEMA + REVISION-SAVE EVENT ONLY** | Durable job/lease, outbox, audit and consumer receipt tables exist. No durable scheduler, retry/dead-letter worker, outbox consumer, cache invalidation consumer or lease-recovery loop is implemented. |
| Next.js reader/query migration | **NOT MIGRATED** | GraphQL, search, article and reader pages still use Prisma repositories and legacy public fields. They have not switched to immutable `publishedRevisionId` snapshots. |
| Publication-scoped cache invalidation | **NOT IMPLEMENTED IN THE JAVA PATH** | No transactional invalidation-event consumer currently updates article, homepage, category, tag and author caches. |
| Prisma writer retirement / production cutover | **NOT IMPLEMENTED** | Prisma remains the sole active application writer and current schema-migration mechanism. No dual writes have been introduced. |
| Durable database reconciliation / recovery | **NOT EXECUTED AGAINST A REAL DATABASE** | No populated deployed Prisma DB has been baselined; no real before/after row/hash/media reconciliation, backup restore, deployment-interruption rehearsal or rollback rehearsal is claimed. |
| Load, security review and deployment | **NOT VERIFIED** | No Java production deployment, load test, penetration test or independent security review has been completed. |

### Verification evidence and exact status

**Earlier Java verification checkpoint**

[Java CI run 47810522745](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47810522745) passed on head `65b8f300`. Its PostgreSQL-enabled phase reported 46 Java tests with zero failures/errors/skips, including ten revision-save integration scenarios, six content-validation tests, eighteen workflow policy tests, seven timezone/DST tests, clean PostgreSQL V1–V6 install and the populated V1–V6 fixture. This run predates V7, service-token authentication, the private command endpoint, TypeScript generation and production demo-auth removal; it is not latest-head verification.

**Full application CI checkpoint**

[Full app run 47810522771](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47810522771) was cancelled overall. Completed green jobs included the web quality/build, Storybook, AI contract/evaluation and Render Blueprint checks. Compose, PostgreSQL browser E2E and Lighthouse did not complete. This is not a full pass and predates the latest production-auth changes.

**Latest current-head checks**

- [Java CI run 47812552545](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47812552545): queued/pending when this QA entry was written.
- [Full app CI run 47812552377](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47812552377): pending when this QA entry was written.
- Several preceding runs were cancelled due to additional commits arriving while the workflows were active; cancellation is not recorded as success or failure.

Use the current GitHub Actions result on the latest PR head before making any release claim. Historical local or older-commit results are not current CI results.

### Required gates before Java becomes authoritative

1. Obtain latest-head green Java and web CI, including V7, service-token verifier/replay tests, OpenAPI generation, production demo-auth policy, PostgreSQL command tests and Render validation.
2. Integrate server-side session IDs, expiry, revocation, rotation and logout while preserving the existing HTTP-only cookie, scrypt hashes, same-origin/CSRF and rate-limiting behavior.
3. Complete Java command parity and publication-scoped workflow authorization; each transition must atomically persist state, audit and outbox data.
4. Implement lease-based scheduler, outbox and cache consumers; test crashes, expired leases, duplicate delivery, backlog, Redis outage and Next.js invalidation recovery.
5. Migrate GraphQL, search, sitemap and public page reads to exact immutable published revisions; verify draft/scheduled isolation and all publication-specific cache boundaries through E2E tests.
6. Run explicit Flyway baseline against a real disposable copy of a populated Prisma database; collect source/target row counts, relationship checks, SHA-256 hashes and media reconciliation.
7. Rehearse backup restore, migration interruption, rollback/forward repair and deployment recovery.
8. Run completed PostgreSQL browser E2E, Compose smoke and Lighthouse on the latest commit; add load testing and independent security review before production claims.
9. Perform one controlled single-writer cutover: stop Prisma writes/migrations in the same release Java becomes the sole editorial writer. Do not dual-write or silently fall back to JSON.

The PR remains draft and unmerged. The current Next.js/Prisma application remains the active product and sole write authority. This branch is an incremental migration foundation, not a production-ready Java cutover.

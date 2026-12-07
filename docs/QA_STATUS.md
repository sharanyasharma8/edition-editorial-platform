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


## Java/Flyway migration, internal editorial commands and production persistence — 7 December 2026

**Branch:** `architecture/edition-2.0-foundation`  
**Draft PR:** [#4 — Java/Flyway migration foundation](https://github.com/sharanyasharma8/edition-editorial-platform/pull/4)  
**Base:** `deploy/edition-production-readiness` (stacked, not a main-branch release)  
**Latest documentation head:** `13230f21bba6bd0c46cfe3e79d011a982dd57fb5`  
**Latest executable/test head:** `65b8f300a8a1efded2237d299e446a5eef48de37` (subsequent change updates this QA/README documentation only).

| Area | Status | Evidence / boundary |
|---|---|---|
| Spring Boot service bootstrap | **IMPLEMENTED — CI VERIFIED** | Java 21 / Spring Boot 4.2.0, liveness/info, Actuator probes and Dockerfile. Java is not deployed as the active editorial writer. |
| Flyway schema V1–V6 | **IMPLEMENTED — CI VERIFIED** | PostgreSQL 16 clean-install and synthetic populated-legacy-schema upgrade both reached v6. |
| Populated legacy migration fixture | **INTEGRATION TESTED** | Two publication IDs, editor/author users, author profile, published/scheduled articles, partial legacy version and media row are retained. Existing PUBLISHED state gets explicitly labelled baseline revision provenance; no reviewer is invented. Legacy schedules do not receive an auto-created job or timezone confirmation. Legacy authors receive no inferred publication membership. This is a fixture test, not a real production database migration. |
| Reconciliation tooling | **IMPLEMENTED — NOT RUN ON REAL DATA** | Repeatable-read SHA-256 snapshots, entity row counts, relationship checks and local-media-reference counts. No source database snapshot or production row/hash comparison is available. |
| Transactional Java draft revision save | **IMPLEMENTED — POSTGRESQL INTEGRATION TESTED** | Ten PostgreSQL scenarios cover complete revision snapshot, live reader projection preservation, idempotent replay/key reuse, active membership recheck, optimistic-version rejection, explicit author assignment, cross-publication IDOR rejection, slug uniqueness and scheduled-job cancellation. Audit and outbox inserts are tested in the same transaction. The service remains an internal Java method, not an HTTP route. |
| Workflow policy | **IMPLEMENTED — UNIT TESTED** | Eighteen tests cover role/ownership checks, exact revision approval, publish/schedule rules, published pointer preservation, unpublish/archive/restore and scheduler-only due publication. |
| Timezone/DST policy | **IMPLEMENTED — UNIT TESTED** | Seven tests cover ordinary local-time conversion, spring-forward gaps, autumn overlaps requiring explicit offsets, invalid offsets and invalid zones. |
| Editorial content validation | **IMPLEMENTED — UNIT TESTED** | Six tests cover supported paragraph/heading/quote format, raw HTML rejection, image URL/path safety, alt text/credits, gallery bounds and scalar SEO metadata. |
| Production persistence mode | **IMPLEMENTED — WEB CI VERIFIED** | Local JSON is allowed in development and the explicit Render Free demo profile. During Next production static generation only read paths may use seed JSON; write methods still fail closed. Normal production runtime without `EDITION_USE_DB=true` / `DATABASE_URL` throws instead of falling back to local JSON. Six unit cases cover these boundaries. |
| Java service-to-service authentication | **NOT IMPLEMENTED** | No short-lived signed service assertion, issuer/audience/expiry/replay validator or verified Java identity adapter. |
| Session revocation integration | **SCHEMA ONLY** | `UserSession` storage exists, but the existing Next.js stateless session cookie/JWT and logout flow are not wired to Java session IDs or revocation. Existing scrypt password verification and CSRF/origin controls remain on the Next.js application. |
| Java editorial HTTP API / OpenAPI | **PARTIAL** | OpenAPI only documents operational endpoints. No editorial command endpoint, stable HTTP error envelope or generated TypeScript client exists. |
| Scheduler/outbox/cache consumers | **SCHEMA + REVISION-SAVE EVENT ONLY** | Durable schedule/outbox/audit tables exist and revision save emits an outbox record. No background scheduler, outbox consumer, lease recovery, cache invalidation consumer or duplicate-consumer recovery tests exist. |
| Next.js reader/studio integration | **NOT MIGRATED** | Reader GraphQL and studio operations still use the existing Prisma repositories. The public read path has not switched to immutable `publishedRevisionId` snapshots. |
| Prisma writer/migrations retirement | **NOT IMPLEMENTED** | Prisma remains the only active application writer and live migration mechanism. No dual writes have been introduced. |
| Real database baseline, reconciliation and recovery | **NOT EXECUTED** | No live populated Prisma database has been baselined or migrated; no real before/after checksums, backup restore, rollback rehearsal or media-object reconciliation is claimed. |
| Load/security/deployment verification | **NOT VERIFIED** | No Java production deployment, load test, penetration test or independent security review has been completed. |

### Latest Java verification

[Java CI run 47810522745](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47810522745) passed on executable/test head `65b8f300`:
- 46 Java tests, zero failures/errors;
- ten PostgreSQL article-revision command scenarios;
- six editorial-content validation tests;
- eighteen workflow-policy tests;
- seven timezone/DST tests;
- clean PostgreSQL V1–V6 install;
- populated synthetic legacy V1–V6 upgrade fixture.

The test process reported zero skipped tests in the PostgreSQL-enabled execution.

### Latest web/product verification

[Full application CI run 47810522771](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47810522771) ran on the same executable/test head `65b8f300`. Its overall conclusion is **cancelled**, not passed, because several long-running jobs were cancelled before completion. Completed green jobs:
- Web quality and production build: TypeScript, ESLint, 27 unit tests across nine test files, Next.js production build and static generation (27 pages).
- Storybook production build.
- AI service contract and deterministic evaluation checks.
- Render Free Blueprint validation.

Not completed in that run:
- Docker Compose smoke: service build/start step cancelled before readiness/login/GraphQL checks.
- PostgreSQL browser E2E: Prisma validation, migration, seed and repeat-seed password check passed; the separate Next build was cancelled, so Playwright did not run.
- Lighthouse: the separate Next build was cancelled, so lab measurements did not run.

The earlier production build failure caused by the storage guard was fixed: build-time read fallback is now limited to `NEXT_PHASE=phase-production-build` and read-only repository functions; production write paths do not inherit that fallback. The successful build above verifies the correction.

### Release gates still open

1. Implement short-lived authenticated Next-to-Java service assertions, issuer/audience/expiry/replay controls and trusted identity mapping.
2. Preserve the current HTTP-only session, scrypt login, CSRF/origin protections, logout and rate-limit guarantees while integrating Java session revocation.
3. Publish editorial REST/OpenAPI commands and stable machine-readable HTTP errors; generate or validate TypeScript clients.
4. Implement Java create, approve, publish, schedule, unpublish and archive command transactions with audit/outbox consistency.
5. Implement durable scheduler/outbox/cache consumers and test worker crashes, expired leases, duplicate delivery, backlog and downstream unavailability.
6. Move Next.js GraphQL/readers and search/cache paths to exact immutable published revisions; prove no draft leakage and publication-scoped cache invalidation.
7. Run the explicit populated-database baseline and V2–V6 upgrade on a real disposable copy of the deployed Prisma database; collect before/after row/hash and media reconciliation; rehearse restore and rollback.
8. Complete the currently cancelled Compose smoke, PostgreSQL browser E2E and Lighthouse checks on a completed run.
9. Only then cut over in one release: disable Prisma writes and Prisma migration deployment at the same time Java becomes the only editorial writer. Independently verify deployment and recovery.

The PR remains draft and unmerged. The existing application remains on Next.js/Prisma; this branch is a staged migration foundation, not production cutover evidence.

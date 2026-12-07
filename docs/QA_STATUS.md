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


## Java/Flyway foundation branch — 7 December 2026

**Branch:** `architecture/edition-2.0-foundation`  
**Base:** `deploy/edition-production-readiness` (stacked on PR #3; not a main-branch release)  
**Status:** implementation added; branch CI pending.

| Area | Status | Evidence / boundary |
|---|---|---|
| Spring Boot module | **IMPLEMENTED — NOT YET VERIFIED** | Java 21 / Spring Boot 4.2.0 Maven module, liveness/info endpoints, Actuator probes and Dockerfile. No editorial API or writes. |
| Flyway clean-schema baseline | **IMPLEMENTED — INTEGRATION TEST ADDED** | V1 mirrors the effective six-table legacy Prisma schema, preserving TEXT IDs, enum values, relationships and indexes. Flyway is disabled by default. |
| Populated Prisma DB adoption | **DOCUMENTED — NOT EXECUTED** | Explicit baseline-only procedure and schema preflight in `docs/DATABASE_MIGRATION.md`; no existing database credentials or snapshot were available. |
| Reconciliation tooling | **IMPLEMENTED — NOT RUN ON REAL DATA** | Read-only counts, relationship checks and SHA-256 entity digests; data reads use one PostgreSQL Repeatable Read transaction. |
| Architecture, security and operations | **DOCUMENTED** | ADRs 0004/0005, migration guide, security threat model, operations runbook and this status log. |
| Java CI | **CONFIGURED — PENDING** | Separate workflow provisions PostgreSQL 16, runs Java/H2 tests and enables the clean-database Flyway integration test. No passing run is claimed until Actions reports success on this branch. |
| Java editorial ownership | **NOT IMPLEMENTED** | Prisma remains the only active editorial writer. Java has no command/query model or role authorization. |
| Complete revisions, approvals and publication pointers | **NOT IMPLEMENTED** | Existing partial Prisma history is retained unchanged. |
| Scheduler leases, transactional outbox, audit trail and durable cache invalidation | **NOT IMPLEMENTED** | Current scheduler and cache behavior remain legacy. |
| Tenant membership, service-to-service identity and revocable sessions | **NOT IMPLEMENTED** | Required before the Java command cutover. |
| Production deployment / load / security / recovery verification | **NOT VERIFIED** | The Render Free deployment is a separate ephemeral demo and does not include Java, durable PostgreSQL, worker or Redis. |

The prior release branch run [#46659237656](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/46659237656) passed its seven existing web, AI, Storybook, Compose, Render, PostgreSQL E2E and Lighthouse jobs on 1 December 2026. It ran on the prior release-branch commit, not this Java foundation branch; it is historical baseline evidence and does not verify the additions above.

### Java verification commands

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify

# In CI, or against a disposable PostgreSQL database:
mvn -B -ntp -f services/editorial-api/pom.xml \
  -Dedition.postgres.integration=true verify
```

### Current release gate

Do not deploy Java as the editorial writer or remove Prisma until:
- Java implements complete revision and publication-pointer semantics;
- authorization and session/service authentication parity tests pass;
- existing populated database baseline and before/after reconciliation succeed;
- scheduler, audit, outbox and cache invalidation recovery tests pass;
- Next.js BFF contract and browser E2E tests are switched to Java in a single-writer cutover;
- backup restore and rollback are rehearsed.

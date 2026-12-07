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


## Java/Flyway migration and internal editorial command foundation — 7 December 2026

**Branch:** `architecture/edition-2.0-foundation`  
**Base:** `deploy/edition-production-readiness` (draft PR #4; stacked, not a main-branch release)  
**Current branch head at this snapshot:** `cd7b5a45d58a0ebffd186d9547874cd433f1600c`  
**Current verification state:** latest-head CI is running. Do not treat earlier successful runs as verification of later migration, authorization-locking or test changes.

| Area | Status | Evidence / boundary |
|---|---|---|
| Spring Boot service bootstrap | **IMPLEMENTED — VERIFIED** | Java 21 / Spring Boot 4.2.0, liveness/info, Actuator probes, Dockerfile; H2 tests pass. Java is not deployed as the editorial writer. |
| Flyway schema V1–V6 | **IMPLEMENTED — CI RECHECK PENDING AT LATEST HEAD** | V1 clean schema; V2 tenancy/revisions/approval provenance/scheduler/outbox/audit/idempotency; V3 explicit article assignments; V4 deferred revision pointers; V5 reader/workflow state separation; V6 assignment-to-membership FK. |
| Clean PostgreSQL migration | **V1–V5 VERIFIED; V6 CURRENT-HEAD RUN PENDING** | PostgreSQL 16 CI applied V1–V5 on commit `5f94d318`; V6 and subsequent SQL/test changes are on the newer head. |
| Populated legacy-schema fixture | **V1–V5 VERIFIED; V6 CURRENT-HEAD RUN PENDING** | Synthetic isolated schema preserves publication/user/article/version/media IDs and content, establishes labelled baseline revision and approval provenance, leaves ambiguous legacy schedules without jobs/timezone confirmation, and avoids author-access inference. This is not an actual production database baseline. |
| Transactional Java revision save | **IMPLEMENTED; EARLIER INTEGRATION PASS, CURRENT RECHECK PENDING** | Internal `saveDraftRevision` uses a trusted-actor type, stored membership/assignment checks, article/publication locking, expected aggregate version, complete revision snapshot/hash, idempotency, audit and outbox in a Spring transaction. The internal method is not exposed via HTTP or called by Next.js. |
| Live reader projection preservation | **IMPLEMENTED — EARLIER POSTGRES TEST PASSED** | V5 separates `workflowStatus` from legacy `Article.status`. Editing an article with a published pointer advances its current working revision while preserving published pointer and existing reader-facing columns. |
| Revision/workflow policy | **IMPLEMENTED — UNIT TESTED** | 18 workflow-policy tests cover role/ownership, exact revision approval, publication pointers, schedule gates, unpublish/archive/restore and trusted scheduler identity. |
| Publication timezone and DST | **IMPLEMENTED — UNIT TESTED** | 7 tests cover normal time conversion, nonexistent spring-forward times, autumn overlaps requiring explicit offset, invalid offsets and invalid timezone IDs. |
| Editorial body/metadata validation | **IMPLEMENTED — UNIT TESTED; LATEST HEAD RECHECK PENDING** | Six tests cover strict paragraph/heading/quote format, raw HTML, image URL/path safety, alt text/credits, gallery bounds and scalar SEO values. |
| Tenant/authentication adapter | **PARTIAL — NOT READY FOR CUTOVER** | Schema membership/session records and internal DB membership checks exist. No short-lived Next-to-Java service-token filter, replay store use, Java identity adapter, cookie-session revocation integration or production HTTP command endpoint exists. |
| API/OpenAPI and TypeScript client | **PARTIAL** | OpenAPI currently documents operational endpoints only. No editorial command contract, stable HTTP error envelope or generated TS client exists. |
| Scheduler/outbox/cache consumers | **SCHEMA + SAVE EVENT ONLY** | Durable job/outbox/audit tables exist; revision saves insert an outbox event. No scheduler worker, outbox consumer, cache invalidation consumer, lease-recovery loop or duplicate-consumer test exists. |
| Next.js reader, studio and GraphQL integration | **NOT MIGRATED** | Existing Next.js/Prisma product stays operational. Public reads still use legacy article fields/status; reader queries have not switched to the immutable published-revision pointer. |
| Prisma writer retirement / production cutover | **NOT IMPLEMENTED** | Prisma remains the only active app writer and migration mechanism. There are no dual writes. |
| Real database reconciliation / restore | **NOT EXECUTED** | No live database access or source snapshot was used. No real before/after row counts, SHA-256 report, backup restore, rollback rehearsal or actual baseline operation is claimed. |
| Load / security / deployment verification | **NOT VERIFIED** | No Java deployment, load test, penetration test or independent security review has been completed. |

### Completed Java verification evidence

- [Java CI run 47808664844](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47808664844) passed on commit `5f94d318`. It reported 39 Java tests with zero failures/errors, including nine PostgreSQL revision-command integration scenarios and populated V1–V5 migration fixture. That run predates V6, publication slug/authorization locking and the final cleanup correction; it is not a pass for the latest branch head.
- [Java CI run 47808833652](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47808833652) verified that the six new content-validator tests pass, but the overall job failed because the legacy-upgrade fixture returned a pooled JDBC connection with its schema still set to a dropped fixture schema. The test has since been fixed to reset connections to `public`, and the clean-schema assertion is explicitly schema-qualified.
- The full existing application CI previously passed on commit `84ba813d` in [run 47803788347](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47803788347). That predates the later Java migration changes and does not verify the current head.

### Current CI links

- [Latest Java pull-request CI](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47809197821)
- [Latest Java push CI](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47809188289)
- [Latest full application CI](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47809197829)

These runs were created for the preceding code head before the latest documentation/permission-backfill amendments. A green result on an older head must not be carried forward as the latest-head result. The next CI run for the current branch head is the release evidence to use.

### Required gates before any Java command endpoint or cutover

1. Current-head Java CI passes V1–V6 clean install, populated fixture upgrade, command integration and content/workflow policy tests.
2. Finish the trusted short-lived service assertion, issuer/audience/expiry/replay handling and BFF identity adapter; preserve legacy cookie, scrypt authentication, CSRF, origin and logout/revocation behavior.
3. Publish editorial OpenAPI command contracts and stable HTTP error envelopes; generate or contract-validate TypeScript clients.
4. Implement and transactionally test create, approve, publish, schedule, unpublish and archive commands; ensure every workflow transition writes its audit/outbox event atomically.
5. Implement lease-based scheduler/outbox/cache consumers and test crashes, expiry, duplicates, backlog and downstream unavailability.
6. Switch Next.js GraphQL/readers to exact immutable published revisions; verify cache invalidation across article, homepage, category, tag and author pages, without draft leakage.
7. Execute the real populated database preflight, explicit baseline, V2–V6 upgrade, source/target SHA-256 reconciliation, backup restore and rollback rehearsal.
8. Only then perform one controlled single-writer cutover, disable Prisma writes/migrations in that release, and independently verify the deployed revision.

The draft PR remains unmerged and the existing application remains on its current Prisma-backed architecture until those gates are evidenced.

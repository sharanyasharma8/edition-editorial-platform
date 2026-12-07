# EDITION QA status

**Snapshot date:** 7 December 2026  
**Default/release branch:** `main`  
**Edition 2.0 merge commit:** `bcc102f109ec80dc4c78a2a5d7104650a8bbc8eb`  
**Merged Java/Flyway foundation PR:** [#4 — Java/Flyway migration foundation](https://github.com/sharanyasharma8/edition-editorial-platform/pull/4)  
**Merged Edition 2.0 workflow/reader PR:** [#5 — Edition 2.0 workflow and immutable reader](https://github.com/sharanyasharma8/edition-editorial-platform/pull/5)

## Current release status

PR #5 is **merged into main**. The merged changes add transactional Java create-draft, revision-save and editorial workflow commands; Flyway V1–V9; the public immutable revision reader; gated Next.js reader adapters; opt-in database session revocation; and opt-in scheduler/outbox workers. The PR did not switch the live CMS routes, active reader, or Render Free demo to Java. Next.js/Prisma remains the active application writer and reader. No dual writes were introduced.

The AI governance and external-processing consent work from PR #1, CI fixes from PR #2, Render Free deployment from PR #3, and the Java foundation from PR #4 are also merged. Follow-up [PR #6](https://github.com/sharanyasharma8/edition-editorial-platform/pull/6) is open for free-tier persistence and AI/security readiness; it is not merged or deployed.

### Open free-tier readiness PR #6

PR #6 adds an optional Render Free + Neon Free PostgreSQL profile while preserving the existing local-JSON Render demo. This is a Next.js/Prisma persistence path, not the Java writer/reader cutover. The branch adds PostgreSQL-backed shared rate limits, database-stored small media uploads (up to the existing 5 MB per-file cap), a seed-only read mode for static generation, single-use external-AI consent, production-default AI sidecar authentication, Flyway V10/V11 compatibility migrations, and incremental media-blob reconciliation evidence.

The PR branch CI has verified Java/Flyway V1–V11 clean install and synthetic populated upgrade (83 PostgreSQL tests, zero failures/errors/skips), web TypeScript/ESLint/unit tests/Next production build, Storybook, AI contract/evaluation and both free-only Render Blueprint validators. PostgreSQL browser E2E without Redis, Lighthouse and Docker Compose were still in progress at the time of this snapshot. See [PR #6](https://github.com/sharanyasharma8/edition-editorial-platform/pull/6) for current check state.

The Neon profile requires a direct/unpooled PostgreSQL URL for Prisma Migrate, has Free-tier capacity/availability limits, and is not a production availability or recovery guarantee. No Neon project has been provisioned or populated and no existing live database has been migrated.

### Latest main-branch verification

[Main-branch CI run 47863530179](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47863530179) completed with **8/8 jobs successful** on main commit `6fcdddf090e2d8df90b0675231b7cdb8e74f70a7`. It passed web TypeScript, ESLint, unit tests and production build; Storybook; Docker Compose readiness, seeded editor authentication and published-only GraphQL; AI contract/evaluation; Render Blueprint validation; live Render health and public-route smoke; PostgreSQL browser E2E (**9/9**); and Lighthouse lab measurements. This is the latest main-branch verification after the release documentation and environment-default updates.

### Final merged PR #5 verification

[Java/PostgreSQL CI run 47852186761](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186761) passed on the final PR head `46ff8dbcd4f272d79021658862f5f1aa9bafe7f4`. The PostgreSQL-enabled Maven phase ran **83 tests with zero failures, zero errors and zero skips**. It covered create-draft, immutable revision saves, workflow transitions, scheduled publication, outbox/cache epochs, public reader queries, V1–V9 clean migration, populated synthetic legacy upgrade, token replay protection and service metadata.

[Full application CI run 47852186850](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186850) completed successfully for every applicable job:
- Web TypeScript, ESLint, unit tests and Next.js production build: **PASS**
- Storybook production build: **PASS**
- Docker Compose smoke with PostgreSQL, Redis, AI and web: **PASS**
- AI service contract and deterministic evaluation: **PASS**
- Render Free Blueprint validation: **PASS**
- PostgreSQL browser E2E: **PASS — 9/9**
- Lighthouse lab measurements: **PASS — 12 samples**
- PR-only live Render health/reader smoke: **SKIPPED** by workflow design; the separate merged-main run [47823907186](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47823907186) had already verified the live Render health profile and HTTP 200 responses for both THE EDIT and FORM routes.

The 83-test PostgreSQL phase is the acceptance result; the preceding H2/unit phase also discovers the same 83 tests but skips the PostgreSQL-specific scenarios by design. The PostgreSQL-enabled phase then executes all 83 with no skips.

### What this verification proves — and does not prove

CI proves the implementation and disposable PostgreSQL fixtures. It does **not** prove that a real populated Prisma database has been baselined or migrated, that Java is deployed in a durable environment, that the existing Studio routes use Java, or that a production rollback/restore has been rehearsed. The Render Free profile remains a resettable demonstration with ephemeral storage and does not run Java, PostgreSQL, Redis, or the background workers.

## Render deployment profile

The Render Free profile defines exactly one Singapore-region Node web service. It does not provision PostgreSQL, Redis-compatible Key Value, the FastAPI sidecar, workers, cron jobs, or persistent disk. It uses checked-in JSON demo content and deterministic in-app AI responses. CMS edits and uploaded media use ephemeral local storage; this remains a portfolio demo, not a durable production publication.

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
- Production demo authentication is allowed only when both `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true` identify the isolated Render Free profile. Editor/author passwords are private Blueprint sync values; production credentials have no repository-example fallback.
- `RENDER_FREE_DEMO=true` lets the health endpoint report the intentionally absent database, Redis, and FastAPI sidecar as skipped dependencies. A configured dependency that fails still fails readiness.
- The AI UI remains in deterministic demo mode and makes no external AI calls.

## Deployment status

**Deployed and owner-verified on Render Free.** Public URL: [https://edition-editorial-platform.onrender.com](https://edition-editorial-platform.onrender.com).

Evidence supplied by the project owner on 1 December 2026:

- The Render dashboard showed the service as **Live**, with the deployment at commit `254396c` (the CI-verified code commit below).
- Opening `/api/health` in the browser returned JSON with `"status":"ok"`, `"service":"edition-web"`, and `"profile":"render-free-demo"`.
- The response listed `"web":true` in `checks` and included `database`, `redis`, and `ai-service` in `skippedDependencies`. The skipped list is the important qualification: those optional services are intentionally not deployed by the Free Blueprint; the aggregate true flags must not be read as proof that PostgreSQL, Redis, or the AI sidecar are running.

The latest main-branch workflow independently contacted the public Render URL. It verified the live health response (`status: ok`, service `edition-web`, profile `render-free-demo`), confirmed that database, Redis, and AI sidecar are explicitly listed as skipped, and received HTTP 200 HTML responses from both `/edit` and `/form`. The first health request needed a retry while the sleeping Free service woke; the final health and route checks passed.

This public smoke does not authenticate to Studio or exercise authenticated CMS mutations, media upload, or AI UI interactions on the live deployment. Those remain manual checks. CI does exercise seeded editor authentication, published-only GraphQL, PostgreSQL workflows and browser behavior in isolated test environments; that is not a substitute for a live authenticated session test.

Follow [the Render deployment runbook](./RENDER_DEPLOYMENT.md) for the one-service Free configuration. Do not add a Free Postgres database for long-term data: this deployment profile intentionally has no durable database or filesystem.

## Known limitations of the Render Free profile

- Free web services sleep after 15 minutes without inbound traffic and take about a minute to wake.
- Render provides 750 Free instance hours per workspace each calendar month. This Blueprint creates one web service.
- The service has an ephemeral filesystem. Local JSON CMS edits, article versions, media uploads and manifests can disappear after spin-down, restart or redeploy.
- No durable PostgreSQL, Redis, persistent disk, worker, or scheduled-publishing job is deployed. Scheduled stories do not publish automatically.
- Rate limiting is process-local in this single-instance demo and resets when the service restarts.
- This profile is suitable for a portfolio preview, not production editorial data or customer accounts.

## Remaining manual checks for the Render Free demo

1. Sign in to the live Studio with the privately configured demo accounts and verify editor/author role boundaries, same-origin mutations and logout.
2. Manually exercise the live deterministic AI assistant and media upload UI; treat all CMS edits and uploads as disposable.
3. Confirm an idle service wakes after the Free sleep period. The latest health smoke needed a retry while the service woke, but did not test a full idle interval.
4. Complete keyboard/focus/screen-reader/zoom-reflow checks, and a human security, privacy and content-rights review before public portfolio promotion.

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


## Historical Edition 2.0 migration snapshot — before PR #5 (7 December 2026)

**Merged source branch:** `architecture/edition-2.0-foundation`  
**Merged PR:** [#4 — Java/Flyway migration foundation](https://github.com/sharanyasharma8/edition-editorial-platform/pull/4)  
**Release branch at that historical snapshot:** `main`  
**Main commit at that historical snapshot:** `803902a4d1dd92af8ea17ec1e64c72e869cc23ea`  
**Java foundation CI head:** `529008d10e0d53f2c81ce2511c14be5cb103a3c6`  
**PR #4 and PR #3:** merged and closed.

### State immediately before PR #5 (historical baseline; superseded by the current release status above and the PR #5 section below)

| Area | State at that snapshot | Evidence and boundary |
|---|---|---|
| Existing product | **PRESERVED** | THE EDIT and FORM continue to use the current Next.js application, GraphQL, REST routes, Studio, search, taxonomy, media, galleries, revisions, previews, sitemap and robots. The Java foundation has not replaced existing product paths. |
| Java/Spring Boot service | **IMPLEMENTED** | Separate Java 21 / Spring Boot 4.2.0 Maven module, Spring MVC, JDBC, PostgreSQL, Actuator, Flyway and non-root Docker image. The service is not deployed as the active writer. |
| Flyway V1–V7 | **IMPLEMENTED — POSTGRESQL CI VERIFIED** | Seven migrations: effective legacy Prisma schema; tenancy/revision/durable-delivery structures; explicit contributor assignment; deferred revision-pointer constraints; workflow state separate from reader visibility; publication-membership assignment constraints; one-use service-request nonces. Existing CUID identifiers remain PostgreSQL TEXT. |
| Clean PostgreSQL migration | **PASS — V1–V7** | CI applied all seven migrations to a clean PostgreSQL 16 schema. Schema checks cover legacy text IDs, revision pointers, tenant tables and migration history. |
| Populated legacy upgrade fixture | **PASS — SYNTHETIC FIXTURE THROUGH V7** | Isolated synthetic PostgreSQL schema retains legacy publication/user/author/article/version/media data and verifies migration provenance, no invented membership/assignment or reviewer identity, no inferred schedule job/timezone confirmation, append-only revision history and successful upgrade through V7. This is not a real production database migration. |
| Prisma data reconciliation | **IMPLEMENTED — NOT RUN ON REAL DATA** | `scripts/reconcile-prisma-data.ts` computes entity counts and SHA-256 digests, checks article/publication, article/author and version/article links, and counts missing local-media references in a PostgreSQL Repeatable Read snapshot. There is no live source database snapshot or source/target report. |
| Java draft-revision transaction | **IMPLEMENTED — 10 POSTGRESQL SCENARIOS PASS** | Complete immutable revision snapshots and SHA-256 hashes; organization/publication membership; explicit author assignment; authorization and article-row locking; aggregate-version checks; scoped idempotency and conflicting-key rejection; relevant schedule cancellation; transactional audit/outbox; preservation of the currently published reader projection while a draft advances. |
| Workflow policy | **IMPLEMENTED — 18 TESTS PASS** | Pure decision policy covers submit/review, request changes, approve/reject, publish/schedule, cancel, unpublish, archive/restore and scheduler-only publication. Most transitions do not yet have matching database-backed Java command transactions. |
| Timezone/DST resolution | **IMPLEMENTED — 7 TESTS PASS** | Local publication-time resolution handles ordinary times, nonexistent spring-forward times, ambiguous autumn overlaps requiring an explicit offset, invalid offsets and invalid zones. |
| Content validation | **IMPLEMENTED — 6 TESTS PASS** | Paragraph/heading/quote format, raw HTML rejection, HTTPS/local media safety, path traversal rejection (including encoded traversal), alt text/credits, gallery limits and scalar SEO metadata. |
| BFF-to-Java authentication | **IMPLEMENTED — JAVA CI VERIFIED** | HS256 signature, exact issuer/audience/scope, subject, issue/expiry and maximum lifetime checks; PostgreSQL one-use `jti` nonce persistence and replay rejection. The filter protects only `/internal/v1/**`. Missing secret fails closed. |
| Private Java revision endpoint | **IMPLEMENTED — JAVA CI VERIFIED** | `POST /internal/v1/publications/{publicationId}/articles/{articleId}/revisions`. Actor comes from the verified signed token; organization is resolved from the publication; membership and assignment are rechecked in PostgreSQL. |
| OpenAPI and TypeScript generation | **IMPLEMENTED — FULL WEB CI VERIFIED** | OpenAPI 3.1 contract describes the private revision command and stable error envelope. `openapi-typescript` generation runs before dev, typecheck and build; generated declarations are reproducible build output and ignored by Git. |
| Next.js server-only BFF helper | **IMPLEMENTED — NOT WIRED INTO CMS ROUTES** | `src/lib/java-editorial-client.ts` calls the existing `getSession()`, derives the actor itself, issues a short-lived service token, requires HTTPS outside local development and calls Java with no-store, redirect rejection and timeout. Existing editor/API routes do not call it yet. |
| Demo authentication and rate limiting | **IMPLEMENTED — RENDER/CI VALIDATED** | Production demo identities are accepted only when both `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true` are explicit. Render passwords are private Blueprint sync values; no production example-password fallback exists. Production rate limiting fails closed if Redis is unavailable. The PostgreSQL E2E job now provisions Redis and sets `REDIS_URL` rather than disabling rate limiting. |
| Session revocation | **SCHEMA ONLY — NOT INTEGRATED** | `UserSession` exists, but the existing stateless Next.js session cookie/logout lifecycle is not yet backed by revocable server-side session IDs. Existing scrypt password verification remains on the Next.js DB path. |
| Full editorial command parity | **NOT IMPLEMENTED** | Java has the draft-revision transaction and pure workflow policy. Complete DB-backed create, submit/review, approve/reject, publish, schedule/cancel, unpublish and archive command parity is still required. |
| Scheduler, outbox and cache consumers | **SCHEMA + REVISION-SAVE EVENT ONLY** | Job/lease, outbox, audit and consumer receipt structures exist. Durable scheduler/recovery, outbox consumer, retry/dead-letter handling and cache invalidation workers are not implemented. |
| Java reader APIs and Next.js read migration | **NOT IMPLEMENTED** | GraphQL, search, article pages, sitemap and public readers still use Prisma and the existing public projection. They have not switched to immutable `publishedRevisionId` snapshots. |
| Prisma writer retirement/cutover | **NOT IMPLEMENTED** | Prisma remains the sole active product writer and schema migration path. No dual writes or production writer switch have been introduced. |
| Real database baseline/reconciliation/recovery | **NOT EXECUTED** | No real populated Prisma database has been baselined or migrated; no production before/after row/hash/media report, restore test or rollback rehearsal exists. |
| Production deployment/load/security review | **NOT VERIFIED** | No Java production deployment, load test, penetration test or independent security review has been completed. |

### Verified Java/Flyway evidence

[Java CI run 47822844567](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47822844567) passed on the final pre-merge Java foundation head `529008d10e0d53f2c81ce2511c14be5cb103a3c6`.

The PostgreSQL-enabled Maven execution reported **55 tests, zero failures, zero errors and zero skips**. It includes:
- 10 PostgreSQL revision-save command scenarios;
- 6 editorial content-validator tests;
- 18 workflow-policy tests;
- 7 timezone/DST tests;
- 7 service-token verifier tests;
- 2 internal service-authentication/replay tests;
- 1 clean Flyway database test;
- 1 populated synthetic legacy upgrade test;
- 3 service-info tests.

The same run applied V1–V7 to the clean PostgreSQL schema and upgraded the populated synthetic legacy fixture through V7. The H2/unit phase also reports 55 discovered tests with 14 PostgreSQL-only cases skipped by design; the PostgreSQL-enabled phase then ran all 55 with zero skips.

### Verified full application CI evidence

[Main-branch full application CI run 47823907186](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47823907186) completed with **8/8 jobs successful** on merged release commit `803902a`. The additional eighth job checks the live Render health profile and both public publication routes.

| Job | Result | Exact verification |
|---|---|---|
| Web quality and production build | **PASS** | Prisma generation/validation, TypeScript, ESLint, Vitest 10 files / 30 tests, Next.js production build and static generation. |
| Storybook production build | **PASS** | Production Storybook build completed. |
| Render Free Blueprint validation | **PASS** | Exactly one Singapore Free web service, correct profile gates, private password sync values, no database/worker/cron resource. |
| AI service contract and evaluation | **PASS** | FastAPI contracts and deterministic evaluation checks. This is not a live-provider factuality or editorial-quality certification. |
| Docker Compose integration smoke | **PASS** | Compose config validated; PostgreSQL, Redis, AI and web services started; app readiness passed; seeded editor authenticated; GraphQL returned published stories only; services were torn down. |
| Browser E2E against PostgreSQL | **PASS — 9/9** | PostgreSQL migration, seed, repeat-seed password-preservation check, Next build, Chromium install and all nine Playwright tests passed. |
| Lighthouse lab measurements | **PASS** | Twelve desktop samples across four reader routes, three samples per route. |

**Vitest coverage caveat:** the suite passed, but the V8 aggregate report shows 7.87% statements, 88.09% branches and 80.76% functions across the collected source set. The CI step does not enforce a global statement-coverage threshold; 7.87% is not broad application coverage and should not be presented as such. Coverage artifact: [edition-unit-coverage](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47818083228/artifacts/16058726667).

**Lighthouse measurements:** all 12 samples scored 100 for Performance, Best Practices and SEO. The two publication homepages scored 98 for Accessibility; the two article pages scored 100. These are repeatable local desktop lab samples, not field Core Web Vitals or formal WCAG 2.2 AA certification. Reports: [edition-lighthouse-reports](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47818083228/artifacts/16058832777).

**Playwright and Compose artifacts:** [PostgreSQL Playwright results](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47818083228/artifacts/16059340384) and [Compose service logs](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47818083228/artifacts/16058003016).

### Resolved CI defects

1. The seed script requires explicit editor and author passwords of at least 12 characters. The PostgreSQL E2E environment had omitted them, and the Compose web container did not pass them through. CI now supplies isolated, non-production test passwords; Compose supplies local-only defaults. Both seed and repeat-seed password-preservation checks pass.
2. The first Redis-less PostgreSQL browser run failed closed by design: Studio login returned “Sign-in protection is temporarily unavailable”, and GraphQL returned a non-OK rate-limit-protection response because production-mode `consumeRateLimit` requires Redis. The E2E job now provisions health-checked Redis and sets `REDIS_URL`; production rate limiting was not weakened. The subsequent browser suite passes 9/9.

### Render deployment status versus CI evidence

At the pre-PR #5 baseline, PR #3 and PR #4 were merged into `main`. The main-branch CI at that point included a real public smoke of the Render URL: the live health profile and both `/edit` and `/form` routes passed. Authenticated Studio login, live CMS mutations, media upload and AI UI interactions were not included in that public smoke and still need manual verification. The Render Free profile remains a resettable portfolio demo with local JSON data and an ephemeral filesystem; do not use it for durable editorial/customer data.

### Remaining release gates after PR #5

1. Preserve the active boundary: do not enable Java writes or reads in the deployed app until the real target database is baselined, migrated and reconciled. Do not dual-write.
2. Complete Java parity for media upload/object lifecycle, contributor administration and taxonomy/publication settings. Existing Studio media, contributor and taxonomy routes remain on the Prisma path.
3. Wire the Java create/revision/workflow BFF clients into the browser-facing CMS routes only after end-to-end tests prove editor/author permissions, same-origin/CSRF checks, rate limits, validation, error handling and idempotency. Do not enable a partial writer cutover that leaves another route writing the same records through Prisma.
4. Keep `EDITION_JAVA_READER_ENABLED=false` until Java is deployed, the full Flyway set (V1–V11 after PR #6 merges) has been adopted on the target database, publication cache epochs are operational, and GraphQL/article/search/author/sitemap parity is verified against the actual data.
5. Run the read-only reconciliation tool against a disposable copy of the populated Prisma database. Record source/target counts, relationship exceptions, SHA-256 evidence and media-reference reconciliation. Do not infer legacy memberships, historical bylines or reviewer identities.
6. Rehearse backup restoration, migration interruption, rollback/forward repair, lease recovery and deployment recovery against that populated copy.
7. Deploy and monitor the Java API, scheduler and outbox workers in a durable environment. Complete load, security, privacy, accessibility and content-rights reviews.
8. Complete the remaining manual live Render checks: authenticated Studio login/role boundaries/logout, media upload and deterministic assistant UI; also verify wake-after-idle. These are checks of the existing demo, not Java cutover.
9. Only after all gates pass, perform a single-writer release: route all editorial commands through Java and disable Prisma writes/migrations in the same release. Retire Prisma write paths only after verified rollback and recovery.


PR #4 and PR #5 are merged. The Java workflow/reader implementation is now in main, but remains staged behind feature flags. Next.js/Prisma remains the active application writer and reader. No Java production deployment, real-data baseline, or writer/reader cutover has occurred.


## PR #5 — Edition 2.0 domain parity and immutable reader (7 December 2026)

Branch: `architecture/edition-2.0-workflow-parity`  
PR: [#5 — transactional workflow command parity](https://github.com/sharanyasharma8/edition-editorial-platform/pull/5)  
Status: **merged into main; not deployed as the active writer/reader**. Current product reader and writer remain Next.js/Prisma.

### Implemented and CI-verified on the PR branch

- Java create-draft, immutable revision-save and database-backed workflow commands (submit/review, approve/reject, publish-now, schedule/cancel, unpublish, archive/restore), with publication-scoped authorization, assignment checks, locks, optimistic versions, idempotency, approval evidence, audit and transactional outbox records.
- Publishing and scheduling require the latest explicit human approval for the exact immutable revision.
- Opt-in PostgreSQL scheduled-publication worker with leases, exact-revision/approval checks, manual-review routing, bounded retries and dead-letter handling.
- Opt-in idempotent outbox consumer and durable publication cache epochs, including automatic epoch initialization for new publications.
- Flyway V8 publication cache epochs and V9 immutable byline snapshots. The V9 legacy backfill uses the current Author profile because old byline history was not stored; this is a migration-time reconstruction, not historical evidence.
- Opt-in PostgreSQL-backed Next.js sessions: random session IDs, expiry/revocation checks, same-user re-login rotation and logout revocation. The flag is disabled by default and requires `EDITION_USE_DB=true`.
- Public Java reader list/detail endpoints joined only through `Article.publishedRevisionId`, with frozen byline snapshots, bounded filters/pagination and a publication cache epoch.
- Server-only Next.js Java command clients and a disabled-by-default Java reader adapter. When enabled, the Java reader fails closed rather than falling back to Prisma. It bypasses legacy Redis reader keys and checks the publication epoch across pages.
- OpenAPI 3.1 contracts, generated TypeScript, PostgreSQL integration tests and reconciled architecture/security/database/API documentation.

### Latest Java evidence

[Java CI run 47852186761](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186761) passed the H2/unit and PostgreSQL phases. The PostgreSQL-enabled phase reported **83 tests, zero failures, zero errors and zero skips**. This includes five reader service/HTTP integration scenarios, seven create-draft scenarios, ten revision-save scenarios, thirteen workflow scenarios, three scheduler/outbox scenarios, V1–V9 clean and populated-synthetic migration tests, and service-token authentication/replay tests.

### Latest full web evidence

[Full web CI run 47852186850](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186850) passed every executed job:

| Job | Result |
|---|---|
| TypeScript, ESLint, unit tests and Next production build | **PASS** |
| Storybook production build | **PASS** |
| Docker Compose integration smoke (PostgreSQL, Redis, AI and web; readiness, seeded editor login, published-only GraphQL) | **PASS** |
| AI service contract and deterministic evaluation | **PASS** |
| Render Free Blueprint validation | **PASS** |
| PostgreSQL browser E2E | **PASS — 9/9** |
| Lighthouse lab measurements | **PASS — 12 samples** |
| Live Render public health and reader smoke | **SKIPPED** on this PR run; the merged-main public smoke is separately verified |

The Lighthouse samples scored **100 Performance, 100 Best Practices and 100 SEO** on every route; Accessibility was **98** on the two publication homepages and **100** on the two article pages. These are repeated local desktop lab measurements, not field Core Web Vitals or a formal WCAG conformance audit. [Lighthouse reports](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186850/artifacts/16073582085).

### Remaining release gates — not demonstrated by CI

1. The live Studio create/edit/publish routes still use Prisma. Do not route them to Java until the BFF command calls preserve full editor behavior, same-origin/CSRF checks, rate limits, content validation, media/contributor operations and error handling end to end.
2. Media upload/object-storage lifecycle, contributor administration and taxonomy/publication settings still need Java domain parity before complete CMS cutover.
3. Keep `EDITION_JAVA_READER_ENABLED=false` until Java is deployed, the full Flyway set (V1–V11 after PR #6 merges) is adopted on the target data, and GraphQL/article/search/author/sitemap parity plus cache-epoch operations are verified.
4. Baseline and migrate a disposable copy of the actual populated Prisma database; compare row counts, relationships, SHA-256 hashes, revision/byline provenance and media references.
5. Rehearse backup restore, migration interruption, rollback/forward repair and deployment recovery on that populated copy.
6. Deploy and operationally monitor the Java API/workers in a durable environment; complete load, security, privacy and accessibility reviews.
7. Only then perform the single-writer cutover: route all editorial writes through Java and disable Prisma writes/migrations in the same release. Never dual-write or silently fall back to JSON/Prisma.

No real populated Prisma database, production Java deployment credentials or restore rehearsal were supplied in this task. Those release gates therefore remain open; the successful CI suites use disposable PostgreSQL fixtures and do not prove production migration or cutover.

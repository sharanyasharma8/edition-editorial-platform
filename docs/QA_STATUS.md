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

**The project owner reports that the Render Free service has been deployed.** Public URL: [https://edition-editorial-platform.onrender.com](https://edition-editorial-platform.onrender.com).

The URL has been recorded from the project owner. An independent HTTP health check and post-deployment reader/CMS smoke test are still pending: the host could not be retrieved from the assistant's network environment, so no HTTP status or runtime behaviour is claimed here. In the Render dashboard, confirm the latest deploy is **Live**, then verify that `/api/health` returns HTTP 200 and identifies the `render-free-demo` profile.

Follow [the Render deployment runbook](./RENDER_DEPLOYMENT.md) for the expected one-service Free configuration and the post-deployment test list. Do not add a Free Postgres database for long-term data because Render Free Postgres expires after 30 days.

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

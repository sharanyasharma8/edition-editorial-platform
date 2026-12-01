# EDITION QA status

**Snapshot date:** 1 December 2026  
**Release branch:** `deploy/edition-production-readiness`  
**Purpose:** evidence log for the current deployment-readiness workstream. This is not a production release certification.

## Latest completed CI evidence before the final E2E and WAF fixes

GitHub Actions run [#46641100832](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/46641100832) completed on 1 December 2026 at release head `fe5816cd8672f16bcecce039c5c4484a73796b34`. It verifies the application/infrastructure changes before the last E2E credential-alignment, repeat-seed safeguard and WAF body-size override commits.

| Job | Result | Evidence / limitation |
|---|---|---|
| Web quality and production build | **PASS** | Prisma generation/validation, TypeScript, ESLint, unit tests/coverage and Next production build passed on the release branch. |
| AI service contract and evaluation | **PASS** | FastAPI contracts and deterministic evaluation passed. This does not establish factuality or live-provider quality. |
| Docker Compose integration smoke | **PASS** | All services started; readiness, seeded editor login and published-only GraphQL smoke checks passed. |
| Storybook production build | **PASS** | Storybook built. Existing bundle and optional-content warnings remain. |
| Browser E2E against PostgreSQL | **FAIL — 8 passed, 1 failed** | The standalone runtime and all publication/CSS checks passed. The remaining author-login check failed because the test typed `author-demo-pass` while the database seed was configured with `DEMO_AUTHOR_PASSWORD=edition-demo-pass`. The latest branch now reads credentials from the same environment used by the seed and includes a repeat-seed password-preservation check. Fresh E2E verification is pending. |
| Lighthouse lab measurements | **PASS** | The final recorded run audited four representative reader routes (THE EDIT home/article and FORM home/article) with three samples each. Scores ranged Performance 0.99–1.00, Accessibility 0.98–1.00, Best Practices 1.00 and SEO 1.00. These are lab measurements on the CI runner, not field Core Web Vitals. Some non-blocking diagnostics (responsive image savings, render-blocking resources and modern/legacy JS transfer) remain. |
| Terraform format and validation | **PASS** | `terraform fmt -check -recursive`, `terraform init -backend=false -lockfile=readonly` and `terraform validate` passed against the committed stack and provider lockfile. No AWS plan or resources were created. |

Artifacts for run #46641100832 include the Playwright screenshot/trace, Lighthouse JSON/HTML reports, Docker Compose logs and unit coverage. The reported scores and single E2E failure were confirmed from these artifacts and job logs.

## Final changes on the current release branch — awaiting a fresh CI run

The current branch contains these changes. They are implementation changes, not yet verified passes until GitHub Actions completes against this branch:

| Area | Change | Verification still required |
|---|---|---|
| Playwright standalone runtime | E2E web server copies `.next/static` and `public` into the standalone runtime before launching it. | Confirmed in the last CI run; all but one E2E test passed. |
| E2E regression coverage | Publication identity test checks the document description and a computed site-header background colour. | Confirm assertions pass on CI. |
| SEO metadata | Root metadata remains configured; publication, article, category, tag and search routes now supply descriptions. `htmlLimitedBots` is configured to keep metadata in the initial HTML head for HTML-only consumers. | Confirm Lighthouse SEO/meta-description assertion passes and inspect generated HTML. |
| LCP and image delivery | Publication/article lead images now set high fetch priority, and article/card images use more realistic responsive `sizes` and reduced image quality. | Re-run Lighthouse on all four representative routes; review LCP and image savings. |
| Contrast | Muted text and FORM accent tokens were darkened. | Lighthouse accessibility scored 0.98–1.00 on the four representative routes; manual WCAG review remains open. |
| Browser cache | The no-store headers remain on sensitive/API resources. The Lighthouse back-forward-cache diagnostic is a warning because no-store is intentional for those resources. | Inspect final browser audit; do not weaken security headers merely to make this score pass. |
| CI reliability | Node installs use `npm ci --include=dev`; unit tests use `NODE_ENV=test`; Terraform uses the committed provider lockfile in read-only mode. E2E author/editor credentials now come from the same environment as the seed. | Fresh CI required after the last fixes. |
| AWS deployment | Terraform provisions a WAF-protected ALB, private ECS Fargate web/AI task, RDS, Redis, S3/CloudFront, Secrets Manager, EventBridge scheduler, logs and alarms. Scheduled publishing stays disabled during bootstrap/migrations and is activated only after health checks. | Terraform syntax/format passed. A reviewed, account-specific `terraform plan`, staging apply and runtime smoke test remain. |

## Previously verified local checks

The following were recorded for the local 11 November 2026 workspace snapshot. They are historical evidence and do not replace a new run against the current release commit.

| Check | Result | Evidence and limits |
|---|---|---|
| npm dependency install | **PASS** | `package-lock.json` is present; clean installs should use `npm ci`. |
| Prisma validation/client generation | **PASS** | Local `prisma validate` and `prisma generate` passed. |
| TypeScript typecheck | **PASS** | `tsc --noEmit` passed. |
| ESLint | **PASS** | `eslint .` completed without errors. |
| Vitest / React Testing Library | **PASS — 16/16** | Seven unit-test files passed in the local run. |
| Next.js production build | **PASS** | Production build generated static pages and build traces. |
| Playwright E2E | **PASS — 9/9** | A prior local run passed with isolated PostgreSQL and Redis. This does not override the more recent CI failure above. |
| Storybook build | **PASS WITH WARNINGS** | Storybook output generated; bundle and optional MDX warnings remain. |
| FastAPI tests | **PASS — 14/14** | Service tests include privacy/consent gates. |
| Deterministic AI contract evaluation | **PASS — 15/15** | Three scenarios × five contract checks; not an editorial-quality or factuality score. |
| Python compilation | **PASS** | `python -m compileall -q app tests evaluate.py` passed in the service directory. |
| FastAPI process integration | **PASS** | Local Uvicorn health and protected endpoint checks passed; no external LLM call was exercised. |

## Production readiness gates still open

- Fresh CI passes on the exact latest release PR commit, especially PostgreSQL E2E after the credential and repeat-seed fixes, plus WAF Terraform validation.
- AWS account inputs: protected staging/production GitHub Environments, OIDC role and least-privilege policy, remote state bucket, VPC/subnets and egress, ACM certificate, domain/DNS and cost approval.
- Staging deployment and smoke test of login, RBAC, both publications, CMS edits, DB persistence, S3 upload/CloudFront retrieval, AI demo route, scheduled publishing, WAF metrics and CloudWatch alarms.
- RDS restore drill and Redis failover verification. Configured backups alone are not proof of restoreability.
- Manual WCAG 2.2 AA-oriented review: keyboard-only use, focus order/visibility, screen-reader labels, zoom/reflow, reduced motion and contrast on all major reader/CMS routes. No conformance claim is made.
- Responsive visual review across mobile, tablet and desktop for reader pages, login, CMS editor and media library.
- Security/privacy review, account lifecycle (password reset/MFA/invitations), dependency/container review, penetration testing, and approval before enabling external AI processing.
- Replace or verify demo editorial material and every image license/permission/credit before public launch.

## Reproduction commands

```bash
# From repository root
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

# Terraform configuration validation (no AWS resources are created)
terraform -chdir=infra/aws/terraform fmt -check -recursive
terraform -chdir=infra/aws/terraform init -backend=false -input=false
terraform -chdir=infra/aws/terraform validate

# Python AI service
cd services/ai
pytest -q
python evaluate.py
```

A green CI run and a successful Terraform validation do not prove a production deployment. The deployment workflow is manual-only and requires account-specific inputs, reviewed costs and an approved staging-to-production release.

# EDITION QA status

**Snapshot date:** 1 December 2026  
**Release branch:** `deploy/edition-production-readiness`  
**Verified head:** `706e3dc8a6bf318955a81677d4f7aa5a3ce3f1e8`  
**Pull request:** [#3 — Prepare EDITION for AWS release](https://github.com/sharanyasharma8/edition-editorial-platform/pull/3)

## Final CI result

<badge>PASS — all 7 jobs</badge>

GitHub Actions run [#46646464750](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/46646464750) completed successfully on the exact verified head above.

| Job | Result | Evidence |
|---|---|---|
| Web quality and production build | **PASS** | Prisma generation/validation, TypeScript, ESLint, unit tests/coverage and Next.js production build passed. |
| AI service contract and evaluation | **PASS** | FastAPI contract tests and deterministic evaluation passed. This is not a model factuality or live-provider quality certification. |
| Storybook production build | **PASS** | Production Storybook build completed. |
| Docker Compose integration smoke | **PASS** | Compose config validated; web, database, Redis and AI services started; readiness, seeded editor sign-in and published-only GraphQL checks passed. |
| Terraform format and validation | **PASS** | Strict `terraform fmt -check -recursive`, init with committed provider lockfile in read-only mode, and `terraform validate` all passed. No cloud resources were created. |
| Browser E2E against PostgreSQL | **PASS — 9/9** | PostgreSQL migrations and seed completed, a second seed with changed candidate passwords preserved the existing accounts, and all nine Playwright tests passed. |
| Lighthouse lab measurements | **PASS** | Three samples each across THE EDIT home/article and FORM home/article; category and key-audit results below. |

### Lighthouse results

Latest run artifact: [Lighthouse JSON and HTML reports](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/46646464750/artifacts/15488466388).

Across the 12 samples (four routes × three runs):

| Measurement | Observed result |
|---|---:|
| Performance | **98–100** |
| Accessibility | **98–100** |
| Best Practices | **100** |
| SEO | **100** |
| Largest Contentful Paint | **~0.53–0.84 seconds** |
| Cumulative Layout Shift | **0** |
| Color contrast audit | **100%** |
| Meta description audit | **100%** |
| Back/forward cache audit | **100%** |

These are Lighthouse desktop lab measurements from the GitHub Actions runner. They are not field Core Web Vitals, a formal WCAG 2.2 AA audit, or a guarantee of identical performance on every device/network.

## Issues found and fixes implemented

| Issue | Fix |
|---|---|
| Unit tests inherited React's production runtime and failed on `React.act`. | Unit test step explicitly uses `NODE_ENV=test`. |
| Playwright standalone server initially omitted static assets, resulting in unstyled pages. | E2E server prepares the standalone runtime with `.next/static` and `public`; visual and metadata assertions were added. |
| Author E2E test used a password that differed from the CI-seeded user. | All studio E2E sign-ins use the same environment credentials as the seed. |
| Re-running the release seed could have reset operator-rotated user passwords. | User upserts preserve existing password hashes; PostgreSQL CI explicitly verifies this behavior. |
| Multipart upload size could be bypassed when Content-Length was absent. | Media route enforces a streaming cap on the whole request before multipart parsing, then applies per-file size, MIME and binary-signature checks. |
| A WAF body-size block could reject valid 5 MB editorial uploads before application validation. | AWS WAF counts that specific managed size rule; the application applies the bounded 5 MB validation. |
| Scheduled publishing could start during initial bootstrap or migrations. | The deploy workflow keeps the EventBridge target disabled until the service passes HTTPS readiness. |
| Migration/scheduler tasks were receiving unused secrets. | Task definitions now expose only the secrets each one needs. |
| Terraform validation initially pointed to a nonexistent directory and the configuration needed formatting. | The real stack is present, formatted, provider-pinned and validated in CI. |

## Deployment status — important distinction

**The repository is prepared for a controlled AWS deployment, but no AWS deployment has been performed.** CI proves that the code, container integration, browser flows, Lighthouse checks and Terraform configuration pass. It does not prove that the target AWS account, network, domain, costs or runtime behavior are ready.

The manual-only [Deploy EDITION to AWS](../.github/workflows/deploy-aws.yml) workflow requires the account-specific setup in [the AWS deployment runbook](./AWS_DEPLOYMENT.md):

- protected GitHub Environments named `staging` and `production`, with production approval;
- least-privilege AWS OIDC role and trust policy;
- remote Terraform state bucket with encryption/versioning/locking;
- existing VPC, public/private subnets and private-task egress;
- ACM certificate, domain/DNS and regional availability;
- cost approval and staging smoke-test approval.

The deployment workflow intentionally does not run automatically on PRs or pushes. The AWS deployment will remain manual until those prerequisites are configured and reviewed.

## Production gates still open after CI

- Run the manual workflow against **staging** and verify ALB/TLS, login and RBAC, article create/edit/publish, durable database writes, S3 upload/CloudFront retrieval, AI demo behavior, scheduler, WAF metrics and CloudWatch alerts.
- Perform an RDS restore drill and validate Redis failover/recovery. Automated backups alone are not proof of recoverability.
- Complete a manual WCAG 2.2 AA-oriented review (keyboard, focus order, screen reader, zoom/reflow, reduced motion) and responsive visual review of reader and CMS pages.
- Complete security/privacy, dependency/container and penetration testing. Add MFA, account invitations and password reset before onboarding a broader editorial team.
- Confirm legal rights, image licenses and credits for all demo editorial material before publishing publicly.
- Review production AWS cost and scaling configuration against expected traffic before enabling the production environment.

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

# Terraform configuration checks (no AWS resources are created)
terraform -chdir=infra/aws/terraform fmt -check -recursive
terraform -chdir=infra/aws/terraform init -backend=false -lockfile=readonly
terraform -chdir=infra/aws/terraform validate

# FastAPI service
cd services/ai
pytest -q
python evaluate.py
```

# EDITION — Multi-brand editorial publishing platform

EDITION is a portfolio project exploring how two distinct digital publications can share one publishing platform, editorial workspace, content model, and design system.

- THE EDIT (`/edit`) — fashion, beauty, culture, and lifestyle.
- FORM (`/form`) — architecture, interiors, art, and design.

Each publication has its own identity while sharing the same Next.js application and CMS. The project combines reader-facing editorial pages with role-aware content management and an optional AI editorial assistant.

## Live demo

Open EDITION on Render (Link: https://edition-editorial-platform.onrender.com) — public deployment URL supplied by the project owner.

## Project status

EDITION is deployed as a Render Free portfolio demo at the URL above. The deployment configuration and Java/Flyway foundation are merged into `main`. The latest main-branch CI run 47863530179 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47863530179) passed all 8/8 jobs, including the web production build, Storybook, Docker Compose, PostgreSQL browser E2E (9/9), AI checks, Render Blueprint, live Render health/public-route smoke and Lighthouse. The live health response confirmed the `render-free-demo` profile and explicitly reported database, Redis and AI sidecar as skipped services. Authenticated live Studio login, CMS writes, media upload and AI UI interactions still need manual verification.

The default Free profile serves checked-in sample content and deterministic in-app AI responses. It does not provision a database, Redis, a separate AI service, a background worker, scheduled publishing, or persistent disk. An optional Neon Free PostgreSQL deployment profile (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/RENDER_DEPLOYMENT.md#optional-neon-free-database-profile) is also provided for testing the existing Prisma-backed CMS with persisted database records; it is a separate deployment and is not the Java/Flyway cutover. Demo login is enabled only for the explicit Render Free profile through `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true`; editor/author passwords are private Blueprint sync values. CMS edits and media uploads use ephemeral local storage and may disappear after restart or redeploy. This is a portfolio demo, not a production publication.

- Render deployment guide (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/RENDER_DEPLOYMENT.md)
- QA status and verification evidence (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/QA_STATUS.md)
- Architecture overview (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/ARCHITECTURE.md)

## Features

### Reader experience
- Separate THE EDIT and FORM publication homepages.
- Long-form article pages, category and tag listings, search, and author profiles.
- Published-content filtering for reader-facing queries.
- Metadata and social-sharing metadata for publication and article routes.

### Editorial studio
- Editorial dashboard and role-aware author/editor access.
- Story creation, editing, private previews, publishing controls, and version history.
- Contributor profile management.
- Publication sections and shared-tag management.
- Media library with JPEG, PNG, and WebP uploads.
- Article hero images and galleries, including alt text and image credits.

### Editorial assistant
- Deterministic demo suggestions are available without an external model provider.
- An optional FastAPI service provides the separate AI-service integration.
- External model processing is disabled by default and requires server-side enablement plus request-level editor consent.
- AI suggestions are for human review; the assistant does not publish stories.

## Technology stack

| Area | Technology |
|---|---|
| Web application | Next.js 15 App Router, React 19, TypeScript |
| UI and styling | CSS, shared design system, Storybook |
| Reader API | GraphQL Yoga |
| CMS/API operations | Next.js REST route handlers |
| Durable data option | PostgreSQL, Prisma ORM, SQL migrations |
| Demo data mode | Local JSON repository |
| Optional cache | Redis |
| AI service | Python, FastAPI, Pydantic |
| Tests | Vitest, React Testing Library, Playwright, pytest |
| Quality tooling | ESLint, TypeScript, Lighthouse CI |
| Local orchestration | Docker and Docker Compose |
| CI | GitHub Actions |

## Application routes

| Route | Purpose |
|---|---|
| `/edit` | THE EDIT homepage |
| `/form` | FORM homepage |
| `/{brand}/{articleSlug}` | Published article |
| `/{brand}/category/{categorySlug}` | Publication category |
| `/{brand}/tag/{tagSlug}` | Tag listing |
| `/{brand}/search` | Publication search |
| `/author/{authorSlug}` | Author profile |
| `/studio` | Editorial studio and dashboard |
| `/studio/stories/new` | Create a story |
| `/studio/stories/{id}/edit` | Edit a story |
| `/studio/stories/{id}/versions` | Story version history |
| `/studio/stories/{id}/preview` | Authenticated private preview |
| `/studio/contributors` | Contributor management |
| `/studio/taxonomy` | Sections and tags |
| `/studio/media` | Media library |
| `/studio/design-system` | Design-system reference |

### API surface

- `GET/POST /api/graphql` — reader-facing GraphQL endpoint.
- `/api/auth/login` and `/api/auth/logout` — studio authentication.
- `/api/cms/articles` and `/api/cms/articles/{id}` — story operations.
- `/api/cms/articles/{id}/publish` and `/versions` — publishing and version history.
- `/api/cms/media` — media upload and listing.
- `/api/cms/contributors` — contributor operations.
- `/api/cms/taxonomy` — publication sections and shared tags.
- `/api/assistant` and `/api/assistant/stream` — editorial-assistant operations.
- `/api/health` and `/api/health/live` — readiness and liveness.

## Run locally

### Requirements

- Node.js 22.x (the Render service is pinned to 22.23.5).
- npm, included with Node.js.
- Git, if cloning the repository.

PostgreSQL and Redis are not required for the default local JSON demo. Docker is only required for the optional multi-service setup.

### Start the web application

Clone the repository and create a local environment file:

```bash
git clone https://github.com/sharanyasharma8/edition-editorial-platform.git
cd edition-editorial-platform
cp .env.example .env.local
```

On Windows PowerShell, use:

```powershell
Copy-Item .env.example .env.local
```

Edit `.env.local` before starting the app:

- Set `SESSION_SECRET` to a long, random value.
- Local demo login is available outside production. Production demo login is rejected unless both `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true` identify the isolated Render Free portfolio profile.
- Keep `EDITION_USE_DB=false` for the local JSON demo.
- Keep `AI_PROVIDER=demo` for deterministic AI suggestions.

Install dependencies and start the development server:

```bash
npm ci
npm run dev
```

Open Link: http://localhost:3000 (Link: http://localhost:3000). The root route redirects to `/edit`.

### Local demo accounts

The example environment file contains these local-only defaults:

| Role | Email | Example password |
|---|---|---|
| Editor | `editor@edition.studio` | `edition-demo-pass` |
| Author | `author@edition.studio` | `author-demo-pass` |

You can replace the local email addresses and passwords with `DEMO_EDITOR_EMAIL`, `DEMO_EDITOR_PASSWORD`, `DEMO_AUTHOR_EMAIL`, and `DEMO_AUTHOR_PASSWORD`. These are development defaults only. The Render Blueprint asks for separate unique editor and author passwords as private sync values; it does not store them in source control. Do not reuse local demo passwords.

### Optional: run the full Docker Compose stack

The Compose configuration starts PostgreSQL, Redis, the FastAPI assistant, and the Next.js application. Create a Compose environment file:

```bash
cp .env.example .env
```

Set strong, unique values for `SESSION_SECRET` and `AI_SERVICE_TOKEN`, then run:

```bash
docker compose up --build --wait
```

Open Link: http://localhost:3000 (Link: http://localhost:3000). Stop the services with:

```bash
docker compose down
```

To also delete the local database, cache, and upload volumes, run `docker compose down --volumes`. This permanently deletes data stored in those local Compose volumes.

### Optional: use a separately managed PostgreSQL database

Set `EDITION_USE_DB=true` and configure `DATABASE_URL` in `.env.local`. Then run:

```bash
npx prisma generate
npx prisma migrate deploy
npm run db:seed
```

Redis can be configured separately through `REDIS_URL`. It is optional for the local demo.

### Optional: run the FastAPI service independently

The Next.js application can use deterministic demo behaviour without a separate AI process. To start the Python service:

```bash
cd services/ai
python -m venv .venv
# Activate the virtual environment, then:
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8001
```

The health endpoint is Link: http://localhost:8001/v1/health (Link: http://localhost:8001/v1/health). The service defaults to deterministic demo mode. The optional OpenAI provider requires `OPENAI_API_KEY`, `AI_EXTERNAL_PROCESSING_ENABLED=true`, and per-request editor consent before unpublished draft text is sent to an external provider.

## Deploy on Render Free

The repository-root `render.yaml` (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/render.yaml) is a Render Blueprint. It defines one free web service:

| Setting | Configuration |
|---|---|
| Service | `edition-editorial-platform` |
| Runtime | Node.js 22.23.5 |
| Region | Singapore |
| Plan | Free |
| Health check | `/api/health` |
| Content mode | Local JSON demo repository; ephemeral CMS writes |
| AI mode | Deterministic in-app demo |
| Additional services | None |

To create another deployment:

1. Open the Render Dashboard (Link: https://dashboard.render.com/).
2. Select New → Blueprint and connect this GitHub repository.
3. Select the default `main` branch, which contains the current `render.yaml` Blueprint.
4. Review the Blueprint. It should create exactly one Singapore-region Free web service—no database, Key Value store, worker, cron job, or persistent disk.
5. Render generates `SESSION_SECRET`. Supply unique editor and author passwords when prompted for the private `DEMO_EDITOR_PASSWORD` and `DEMO_AUTHOR_PASSWORD` sync values. The account emails are `editor@edition.studio` and `author@edition.studio`. Keep those passwords private; they are never committed.
6. Apply the Blueprint and follow the build/deploy logs in the Render dashboard.
7. When the service shows Live, open its `onrender.com` URL and check `/api/health`. The health endpoint should return HTTP 200 and identify the `render-free-demo` profile.

The Blueprint builds Next.js in standalone mode, copies the static and public assets into the runtime output, then starts the standalone server. Render's generated public URL is mapped to `NEXT_PUBLIC_SITE_URL`.

For a detailed runbook, see docs/RENDER_DEPLOYMENT.md (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/RENDER_DEPLOYMENT.md).

### Render Free limitations

Render Free is intended for hobby projects, previews, and experimentation—not production applications. This project deliberately accepts the following limitations:

- Free web services spin down after 15 minutes without inbound traffic. The next request wakes the service, typically in about a minute.
- Render includes 750 Free instance hours per workspace per calendar month. Other Free services in the same workspace use the same allowance.
- The filesystem is ephemeral. CMS edits, article revisions and media uploads may be lost after spin-down, restart or redeploy; use sample content only and treat all writes as disposable.
- Free Render Postgres expires after 30 days; this Blueprint does not create a database.
- There is no persistent disk, Redis, background worker, or scheduled-publishing process in this profile. Scheduled stories will not publish automatically.
- Render can restart Free services at any time. Do not use the demo for real customer accounts or important editorial data.

See Render's official Free instance documentation (Link: https://render.com/docs/free) for current limits. Plan details can change.

## Java editorial migration foundation

The Java 21 / Spring Boot 4.2 service and its Edition 2.0 extension are
merged into `main` through PR #5 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/pull/5).
Flyway V1–V9 preserve legacy TEXT identifiers and add tenancy, immutable
article revisions and byline snapshots, workflow/audit/outbox data,
scheduled-publication jobs, one-use BFF token nonces and publication cache
epochs.

The merged Java service contains:
- Transactional draft creation and immutable revision saves with explicit
  membership/assignment checks, optimistic versions, idempotency, hashes,
  audit and outbox records.
- Database-backed submit/review/approve/reject/publish/schedule/cancel/
  unpublish/archive/restore workflow commands. Publishing and scheduling
  require explicit human approval for the exact current revision.
- Opt-in leased scheduler and idempotent outbox workers. They remain disabled
  until a durable Java deployment and complete Flyway adoption are verified.
- Public reader endpoints that return only the immutable revision referenced
  by `Article.publishedRevisionId`, including frozen byline details and the
  publication cache epoch.
- Optional PostgreSQL-backed browser-session revocation and re-login
  rotation. This remains disabled by default and requires `EDITION_USE_DB=true`.

The active application has not been cut over. THE EDIT and FORM continue
to use the existing Next.js/GraphQL/Studio experience. The current CMS
create/edit/publish, media, contributor and taxonomy routes remain on
Next.js/Prisma. The Java command BFF clients exist but are not wired into
those routes. The Java reader adapter is gated by
`EDITION_JAVA_READER_ENABLED=false` by default. There are no dual writes,
and Java is not deployed as the active writer or reader.

### Free-tier readiness extension (PR #6)

This follow-up adds an optional Neon Free PostgreSQL Blueprint (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/RENDER_DEPLOYMENT.md#optional-neon-free-database-profile) without changing the existing Render demo. It keeps the application on Next.js/Prisma; Java reader, writer and worker flags remain disabled.

- PostgreSQL-backed shared rate limiting, so production login and assistant limits do not require a separate Redis instance.
- PostgreSQL BYTEA storage for small media uploads, so the database-backed Free profile does not point media metadata at Render's ephemeral filesystem.
- An explicit, read-only seed-content fallback for Next static generation; runtime reads and all writes still require PostgreSQL.
- Production AI sidecar authentication defaults to fail closed, pytest no longer skips its demo-embedding guard, and external-processing consent is single-use.
- Flyway V10/V11 add the shared rate-limit table and optional media-byte column for the future Java schema. The Neon profile itself uses the Prisma migrations, not Flyway.

PR: #6 — free-tier database and AI security readiness (Link: https://github.com/sharanyasharma8/edition-editorial-platform/pull/6). The existing main-branch Render demo remains local-JSON/ephemeral until that separate profile is deliberately deployed.

### Verified Edition 2.0 CI

Java/PostgreSQL run 47852186761 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186761)
passed 83 tests with zero failures, zero errors and zero skips in the
PostgreSQL-enabled phase, including the V1–V9 clean and synthetic legacy
migration tests, create/revision/workflow commands, scheduler/outbox workers,
public reader queries and BFF service-token verification.

Full web run 47852186850 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186850)
passed web typecheck/lint/unit/build, Storybook, Compose, AI contracts,
Render Blueprint, PostgreSQL browser E2E (9/9) and Lighthouse
(12 samples). The PR-only live Render smoke was skipped; the separate
main-branch run 47823907186 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47823907186)
verified the live health profile and both THE EDIT and FORM routes.

These results use disposable CI databases. No real populated Prisma
database has been baselined or migrated, no real source/target reconciliation
or restore rehearsal has been completed, and no Java production deployment
or reader/writer cutover has occurred. Keep
`EDITION_JAVA_READER_ENABLED=false` and `EDITION_WORKERS_ENABLED=false`
until those operational gates are complete. See
QA status (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/QA_STATUS.md), ADR 0004 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/decisions/0004-java-editorial-domain-ownership.md)
and the database migration guide (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/DATABASE_MIGRATION.md).

Run the Java module from the repository root:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify
```

To include PostgreSQL integration tests, configure
`EDITION_DATABASE_URL`, `EDITION_DATABASE_USERNAME` and
`EDITION_DATABASE_PASSWORD` for a disposable database and run:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml -Dedition.postgres.integration=true verify
```

## Quality checks

Install dependencies, then run the applicable checks from the repository root:

```bash
npm run typecheck
npm run lint
npm test
npm run build
npm run build-storybook
```

For browser tests, install Chromium and configure the test database/services as required by the CI workflow:

```bash
npx playwright install chromium
npm run test:e2e
```

For the Python service, from `services/ai` with its virtual environment activated:

```bash
pytest -q
python evaluate.py
```

Useful development commands:

- `npm run storybook` — start Storybook.
- `npm run test:watch` — run Vitest in watch mode.
- `npm run test:coverage` — run unit tests with coverage.
- `npm run db:seed` — seed the configured database.

### Latest recorded CI verification

The latest main-branch run 47863530179 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47863530179) passed 8/8 jobs on `main`, including web quality/production build, Storybook, Docker Compose, AI contract/evaluation, Render Blueprint, live Render health/public-route smoke, PostgreSQL browser E2E (9/9) and Lighthouse. The separate Java/PostgreSQL acceptance run 47852186761 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186761) passed 83 tests with zero failures, errors or skips in its PostgreSQL-enabled phase. The full PR application run 47852186850 (Link: https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47852186850) also passed every applicable job. See the QA status log (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/QA_STATUS.md) for exact evidence and release limitations. CI uses disposable test databases; it does not prove a real-data migration, Java production deployment or writer/reader cutover.
 
## Editorial content and data notes

- New stories require an approved hero-image URL, meaningful alt text, and image credit.
- The media library accepts JPEG, PNG, and WebP images. Galleries support up to 12 assets, each with its own alt text and credit.
- Long-form copy uses a text-based block format: separate paragraphs with a blank line, prefix section headings with `## `, and prefix pull quotes with `>`.
- The renderer outputs text nodes rather than arbitrary HTML.
- Changing a published story to draft or review removes it from the public publication experience and requires confirmation.
- CMS operations enforce permissions on the server; hiding a control in the UI is not the authorization boundary.
- Demo articles reference remote Unsplash images. Review licensing, permissions, and credits before public use.

## Known limitations and security considerations

- The Render Free profile uses local JSON storage and an ephemeral filesystem. CMS edits, revisions, and uploads are not durable.
- PostgreSQL via Prisma is the intended durable data option; it is not provisioned by the Free Blueprint.
- Redis is optional locally. The Render Free profile does not deploy it, so rate limiting is process-local in this demo and resets when the service restarts.
- Scheduled publishing does not run in the Free profile because no worker or cron service is deployed.
- The default AI provider is deterministic demo output, not a live LLM. Automated contract checks do not establish factual accuracy or editorial quality.
- External AI processing is disabled by default. Review privacy, data-processing, and retention requirements before enabling an external provider for unpublished editorial content.
- The current account lifecycle does not include a complete invitation, password-reset, MFA, and administrative recovery workflow.
- This is a portfolio prototype. Complete security, privacy, accessibility, responsive, operational, and content-rights reviews before any production use.

## Documentation

- Architecture (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/ARCHITECTURE.md)
- QA status and verification evidence (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/QA_STATUS.md)
- Render Free deployment runbook (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/RENDER_DEPLOYMENT.md)
- Render Blueprint (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/render.yaml)
- Security notes (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/SECURITY.md)
- Performance notes (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/PERFORMANCE.md)
- Content rights (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/CONTENT_RIGHTS.md)
- AI governance case study (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/AI_GOVERNANCE_CASE_STUDY.md)
- AI service documentation (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/README.md)
- AI evaluation protocol (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/EVALUATION_PROTOCOL.md)

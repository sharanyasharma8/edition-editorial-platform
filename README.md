# EDITION — Multi-brand editorial publishing platform

EDITION is a portfolio project exploring how two distinct digital publications can share one publishing platform, editorial workspace, content model, and design system.

- **THE EDIT** (`/edit`) — fashion, beauty, culture, and lifestyle.
- **FORM** (`/form`) — architecture, interiors, art, and design.

Each publication has its own identity while sharing the same Next.js application and CMS. The project combines reader-facing editorial pages with role-aware content management and an optional AI editorial assistant.

## Live demo

**[Open EDITION on Render](https://edition-editorial-platform.onrender.com)** — public deployment URL supplied by the project owner.

## Project status

EDITION is deployed as a **Render Free portfolio demo** at the URL above. The deployment configuration and Java/Flyway foundation are merged into `main`. Main-branch CI run [47823907186](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47823907186) passed all **8/8 jobs**, including a live smoke of the Render health endpoint and HTTP 200 HTML checks for both `/edit` and `/form`. The live health response confirmed the `render-free-demo` profile and explicitly reported database, Redis and AI sidecar as skipped services. Authenticated Studio login, live CMS writes, media upload and AI UI interactions still need manual verification.

The Free profile serves checked-in sample content and deterministic in-app AI responses. It does not provision a database, Redis, a separate AI service, a background worker, scheduled publishing, or persistent disk. Demo login is enabled only for the explicit Render Free profile through `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true`; editor/author passwords are private Blueprint sync values. CMS edits and media uploads use ephemeral local storage and may disappear after restart or redeploy. This is a portfolio demo, not a production publication.

- [Render deployment guide](./docs/RENDER_DEPLOYMENT.md)
- [QA status and verification evidence](./docs/QA_STATUS.md)
- [Architecture overview](./docs/ARCHITECTURE.md)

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

- Node.js **22.x** (the Render service is pinned to 22.23.5).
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

Open [http://localhost:3000](http://localhost:3000). The root route redirects to `/edit`.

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

Open [http://localhost:3000](http://localhost:3000). Stop the services with:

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

The health endpoint is [http://localhost:8001/v1/health](http://localhost:8001/v1/health). The service defaults to deterministic demo mode. The optional OpenAI provider requires `OPENAI_API_KEY`, `AI_EXTERNAL_PROCESSING_ENABLED=true`, and per-request editor consent before unpublished draft text is sent to an external provider.

## Deploy on Render Free

The repository-root [`render.yaml`](./render.yaml) is a Render Blueprint. It defines one free web service:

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

1. Open the [Render Dashboard](https://dashboard.render.com/).
2. Select **New → Blueprint** and connect this GitHub repository.
3. Select the branch containing `render.yaml` (currently `deploy/edition-production-readiness`).
4. Review the Blueprint. It should create exactly one Singapore-region Free web service—no database, Key Value store, worker, cron job, or persistent disk.
5. Render generates `SESSION_SECRET`. Supply unique editor and author passwords when prompted for the private `DEMO_EDITOR_PASSWORD` and `DEMO_AUTHOR_PASSWORD` sync values. The account emails are `editor@edition.studio` and `author@edition.studio`. Keep those passwords private; they are never committed.
6. Apply the Blueprint and follow the build/deploy logs in the Render dashboard.
7. When the service shows **Live**, open its `onrender.com` URL and check `/api/health`. The health endpoint should return HTTP 200 and identify the `render-free-demo` profile.

The Blueprint builds Next.js in standalone mode, copies the static and public assets into the runtime output, then starts the standalone server. Render's generated public URL is mapped to `NEXT_PUBLIC_SITE_URL`.

For a detailed runbook, see [docs/RENDER_DEPLOYMENT.md](./docs/RENDER_DEPLOYMENT.md).

### Render Free limitations

Render Free is intended for hobby projects, previews, and experimentation—not production applications. This project deliberately accepts the following limitations:

- Free web services spin down after **15 minutes without inbound traffic**. The next request wakes the service, typically in about a minute.
- Render includes **750 Free instance hours per workspace per calendar month**. Other Free services in the same workspace use the same allowance.
- The filesystem is ephemeral. CMS edits, article revisions and media uploads may be lost after spin-down, restart or redeploy; use sample content only and treat all writes as disposable.
- Free Render Postgres expires after 30 days; this Blueprint does not create a database.
- There is no persistent disk, Redis, background worker, or scheduled-publishing process in this profile. Scheduled stories will not publish automatically.
- Render can restart Free services at any time. Do not use the demo for real customer accounts or important editorial data.

See [Render's official Free instance documentation](https://render.com/docs/free) for current limits. Plan details can change.

## Java editorial migration foundation

The `services/editorial-api` module is merged into `main` and contains a Java 21 / Spring Boot 4.2 service with Spring MVC, JDBC, PostgreSQL, Actuator, Flyway V1–V8 and a non-root Docker image. It remains a staged migration foundation: Next.js/Prisma is still the only active product writer and reader API. Java/Flyway CI passed on the final foundation head with 55 PostgreSQL-enabled tests and clean plus synthetic populated V1–V7 migration checks; the full merged main-branch application pipeline passed 8/8 jobs.

The Java domain includes a strict article-content validator, a daylight-saving-safe publication-time resolver, a pure workflow policy, a PostgreSQL-backed immutable draft-revision command, and database-backed submit/review/approve/reject/publish/schedule/cancel/unpublish/archive/restore commands. Draft saves create complete immutable snapshots and SHA-256 hashes, recheck organization/publication membership and explicit author assignments, lock authorization and article rows, enforce aggregate-version concurrency and scoped idempotency, cancel relevant pending schedules, and write audit/outbox records in the same transaction. When editing a published story, the live reader projection and `publishedRevisionId` are preserved.

The private Java revision and workflow commands are exposed only to the server-side BFF:

`POST /internal/v1/publications/{publicationId}/articles/{articleId}/revisions`

It requires a short-lived, single-use HS256 service token with issuer `edition-next-bff`, audience `edition-editorial-api`, scope `editorial:write`, and a unique `jti` persisted in PostgreSQL. The subject comes from the signed token; Java rechecks stored membership and article assignment. OpenAPI 3.1 documents the contract, and TypeScript declarations are generated from it. The server-only Next.js helper is `src/lib/java-editorial-client.ts`; it derives the user from the existing session.

**The revision and workflow endpoints and server-only BFF helpers are not yet connected to the existing CMS routes or editor UI.** They do not replace Prisma or introduce dual writes. Session revocation is not integrated, and full create/review/approve/publish/schedule/unpublish/archive command parity, scheduler/outbox/cache workers, Java reader APIs and immutable-revision GraphQL/search migration are still outstanding.

Flyway V1 is a clean-install schema matching the effective legacy Prisma schema; V2 adds tenancy, immutable revisions and durable delivery structures; V3 adds explicit contributor assignments; V4 defers revision-pointer constraints; V5 separates workflow state from reader visibility; V6 constrains assignments to publication membership; V7 adds one-time service-request nonce storage; V8 adds durable publication cache epochs for idempotent outbox invalidation. The identifiers remain PostgreSQL TEXT values to preserve legacy CUIDs.

**Migration evidence is synthetic, not production-data evidence.** Java CI run [47822844567](https://github.com/sharanyasharma8/edition-editorial-platform/actions/runs/47822844567) passed on the final pre-merge Java foundation head: 55 PostgreSQL-enabled Java tests, zero failures/errors/skips, clean PostgreSQL V1–V7 installation, populated synthetic legacy upgrade through V7, all ten revision-save command scenarios, and service-token verification/replay tests.

Run the Java module from the repository root:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify
```

To include PostgreSQL integration tests, configure `EDITION_DATABASE_URL`, `EDITION_DATABASE_USERNAME` and `EDITION_DATABASE_PASSWORD` for a disposable database and run:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml -Dedition.postgres.integration=true verify
```

See [the database migration guide](./docs/DATABASE_MIGRATION.md) for baseline, reconciliation and rollback procedures. No live Prisma database has been baselined or migrated, no Java production deployment/cutover has occurred, and no real source/target checksum report exists.


### Opt-in Java background workers and database sessions

The Java branch contains a PostgreSQL-backed scheduler and transactional
outbox consumer. The scheduler uses expiring leases and publishes only the
exact current revision with a current human approval; invalid jobs are routed
to manual review. The outbox consumer advances a durable per-publication
cache epoch exactly once per event. Both workers remain disabled unless
`EDITION_WORKERS_ENABLED=true` is set after Flyway V1–V8 have been adopted.
They are not deployed in the Render Free demo.

The web application also has an opt-in database session-revocation mode:
`EDITION_SESSION_REVOCATION_ENABLED=true` requires `EDITION_USE_DB=true` and
the Flyway `UserSession` table. It stores a random session ID, checks it on
authenticated requests, revokes it at logout, and rotates the previous
browser session on re-login. The flag remains false in the Render Free demo.
See [security notes](./docs/SECURITY.md) for its deployment boundary.


### Immutable Java reader (opt-in)

The Java API now exposes public list/detail reads from the exact immutable
`Article.publishedRevisionId` pointer, including frozen author/byline snapshots
and the durable publication cache epoch. The Next.js GraphQL and article
repository has a server-only reader client behind
`EDITION_JAVA_READER_ENABLED=true`. It is disabled by default and requires
`EDITION_USE_DB=true` plus a configured Java API URL. Java read failures fail
closed; the application does not silently fall back to a potentially
inconsistent Prisma result once the switch is enabled.

Do not enable the flag until Flyway V1–V9 have been adopted on the target
database, the Java service is deployed and healthy, the populated reader
migration has been reconciled, and public GraphQL/article/search/sitemap
parity has been verified. The Render Free demo remains on its existing reader
and stateless local JSON profile.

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

The Java/Flyway foundation and full application pipeline are tracked separately. See [the QA status log](./docs/QA_STATUS.md) for exact commit-level results, including the PostgreSQL-enabled Java run, the previous seed-configuration failures, and the rerun after the seed environment correction. A passed Java workflow does not establish a successful Next.js/Compose/browser deployment.
 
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

- [Architecture](./docs/ARCHITECTURE.md)
- [QA status and verification evidence](./docs/QA_STATUS.md)
- [Render Free deployment runbook](./docs/RENDER_DEPLOYMENT.md)
- [Render Blueprint](./render.yaml)
- [Security notes](./docs/SECURITY.md)
- [Performance notes](./docs/PERFORMANCE.md)
- [Content rights](./docs/CONTENT_RIGHTS.md)
- [AI governance case study](./docs/AI_GOVERNANCE_CASE_STUDY.md)
- [AI service documentation](./services/ai/README.md)
- [AI evaluation protocol](./services/ai/EVALUATION_PROTOCOL.md)

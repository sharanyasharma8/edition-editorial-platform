# Render Free deployment

Target: a no-cost portfolio/demo deployment of EDITION, not a production editorial service.

The repository-root `render.yaml` Blueprint creates exactly one Render web service:

| Setting | Value |
|---|---|
| Service | `edition-editorial-platform` |
| Runtime | Node.js 22.23.5 |
| Region | Singapore |
| Plan | Free |
| Health check | `/api/health` |
| Data mode | Local JSON repository; ephemeral editorial writes |
| AI mode | Deterministic in-app demo |
| Other services | None |

The deployment deliberately avoids Render Postgres (free databases expire after 30 days), Render Key Value (free data is not persisted across restarts), background workers, cron jobs, and persistent disks. One free web service also keeps the workspace's 750 monthly Free instance hours focused on the website. The demo-auth exception is enabled only for this isolated profile by `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true`; demo credentials are supplied privately as Blueprint sync values. All CMS and media changes remain ephemeral.

## Deploy from GitHub

1. Merge the Render-readiness pull request into `main`, or select the branch that contains `render.yaml` when creating the Blueprint.
2. Sign in to Render (Link: Link: https://render.com/).
3. In the Dashboard, select New → Blueprint and connect the GitHub repository `sharanyasharma8/edition-editorial-platform`.
4. Use the `render.yaml` Blueprint path. Render reads the Blueprint and shows the single service it will create. Confirm it is named `edition-editorial-platform`, in Singapore, on the Free plan. It must not create a database, Key Value store, worker, or cron service.
5. Render generates `SESSION_SECRET`. Supply unique, long passwords for the `DEMO_EDITOR_PASSWORD` and `DEMO_AUTHOR_PASSWORD` private sync prompts. The account emails are `editor@edition.studio` and `author@edition.studio`. Never commit these values.
6. Review and deploy the Blueprint. The build installs Node dependencies, builds Next.js, and copies `.next/static` and `public` into the standalone runtime. The service starts with `node .next/standalone/server.js`.
7. Open the `onrender.com` URL shown on the Render service page. The Blueprint maps Render's generated `RENDER_EXTERNAL_URL` to `NEXT_PUBLIC_SITE_URL`, which is used for metadata and same-origin mutation checks.
8. Verify `/api/health` returns HTTP 200 and reports the `render-free-demo` profile. Sign in to Studio with the private credentials supplied during Blueprint creation; test editor/author permissions, same-origin mutations and logout.

Render automatically deploys later commits to the linked branch according to the service's deploy settings. Review deploy logs after each release.

## What works in this profile

- Public THE EDIT and FORM publication routes and the checked-in sample articles.
- Studio login using the two private demo accounts; role-aware article operations and media uploads. All changes use local JSON/files and are disposable.
- Deterministic AI helper responses generated inside the Next.js app; no OpenAI key is needed.
- Checked-in sample content and static media, plus local JSON CMS edits and local media uploads while the service process is running.

The health endpoint intentionally marks database, Redis, and the separate AI service as skipped dependencies for this profile. This is not a health-check bypass for a broken configured dependency: if a configured database, Redis service, or AI service fails, the health check fails.

## Important free-tier limitations

- A Free web service spins down after 15 minutes without inbound traffic. The next request wakes it, typically taking about a minute. The first visit after inactivity will therefore be slow.
- Render provides 750 Free instance hours per workspace per calendar month. This Blueprint has one service; other Free services in the same workspace consume the same pool.
- The filesystem is ephemeral. CMS edits, revisions, media uploads and manifests can disappear when the service spins down, restarts or redeploys. Treat them as resettable demo data only.
- There is no durable database, shared cache, persistent disk, background worker, or scheduled-publishing job. Stories marked Scheduled will not publish automatically in this profile.
- Render may restart Free services at any time. Do not use the service for real customer accounts or important editorial data.
- Render's Free plan is intended for exploration and hobby projects, not production applications. Check the current Free instance documentation (Link: Link: https://render.com/docs/free) before deploying; limits can change.

## Optional Neon Free database profile

The repository also includes `render.neon.yaml`. Use this only when you want a no-cost database-persisted Prisma portfolio deployment while keeping the existing Free demo unchanged.

This profile provisions one Render Free Node web service and expects you to supply a Neon PostgreSQL connection string. It does not create any paid Render resources, Redis, a worker, or a cron job. It is an intermediate persistence option: the application remains Next.js/Prisma. It does not deploy Java, run Flyway V1–V11, or complete the Java writer/reader cutover.

### Set it up

1. Create a project on the Neon Free plan and create a database for EDITION.
2. In Neon, open Connect and copy both connection strings: the pooled URL (hostname contains `-pooler`) for `DATABASE_URL`, and the direct/unpooled URL (no `-pooler`) for `DIRECT_URL`. Prisma Client uses the pooler for runtime requests; Prisma Migrate uses the direct connection. Keep both URLs private and retain Neon's TLS parameters.
3. In Render, create a Blueprint connected to `sharanyasharma8/edition-editorial-platform`, select branch `main`, and set the Blueprint file path to `render.neon.yaml` rather than `render.yaml`.
4. When prompted, provide the pooled URL as `DATABASE_URL`, the direct URL as `DIRECT_URL`, and unique passwords of at least 12 characters for `DEMO_EDITOR_PASSWORD` and `DEMO_AUTHOR_PASSWORD`. Those passwords provision the initial database accounts; they are not the hard-coded demo-auth path.
5. Review that the planned service is named `edition-editorial-platform-neon`, uses the Free plan, and does not create any database, Redis, worker, or cron resource on Render. Then deploy.
6. The build uses `EDITION_BUILD_READ_SEED=true` only for read-only static page generation from checked-in sample content; it does not connect to or mutate the database during the build. At service startup, the command runs `prisma migrate deploy`, then `prisma/seed.ts`, then starts the Next.js server. Database-backed runtime requests and all writes require PostgreSQL. The migrations are repeatable; the seed uses upserts and does not reset an already provisioned password on every restart.
7. Verify `/api/health` returns HTTP 200 with `database: true`. Redis may be listed as a skipped cache dependency because rate limits use shared PostgreSQL buckets when Redis is absent. The built-in deterministic AI demo does not require the Python sidecar.
8. Sign in with the initial database accounts and verify article create/edit, draft preview, publishing, and both publication reader paths.

### Important limitations of the no-cost profile

- Neon Free currently lists 1 GB of database storage and 100 compute-unit hours per project per month. Its compute scales to zero after five minutes idle; the first request after idle may incur a cold start. Quota exhaustion can suspend database connectivity until the usage period resets. Check the Neon plan limits (Link: Link: https://neon.com/docs/introduction/plans) before deployment.
- The Neon Free history/instant-restore window is limited. Maintain your own logical export (for example, `pg_dump`) outside the project after important changes; do not treat the free tier as an archival backup service. See Neon backup and restore (Link: Link: https://neon.com/docs/manage/backup-restore).
- Render's web filesystem remains ephemeral. With no S3-compatible bucket, small media uploads are stored as PostgreSQL `BYTEA` data through the existing media route, and are served from the database. The image cap remains 5 MB per file; stored bytes count against the Neon database quota. The optional S3 adapter remains available for larger or higher-volume media needs.
- Scheduled articles are not published automatically in this profile. The Java scheduler/outbox workers are not deployed.
- The public reader and CMS writer still use Prisma. Java BFF clients and the Java immutable reader remain disabled.
- The current Render Free instance can spin down during idle periods. Neon Free and Render Free together are suitable for a low-traffic portfolio preview, not a service with production availability or recovery commitments.

Do not migrate valuable or pre-existing content into this profile until you have an independent export and a tested restore. The default `render.yaml` profile remains available and is not changed by this optional Blueprint. This profile is a portfolio persistence bridge, not the Java/Flyway production cutover; the Java service, reader, scheduler and workers remain disabled.

## Moving beyond the free demo

To retain CMS content and low-volume image uploads in the free portfolio profile, use the optional Neon PostgreSQL deployment. For larger media libraries, prefer a separately budgeted object-storage service rather than growing the database with binary data. Reliable backups, scheduled workers, always-on compute and production recovery guarantees require infrastructure beyond these free tiers. This guide intentionally provisions no paid resources.

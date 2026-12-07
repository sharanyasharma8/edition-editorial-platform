# Render Free deployment

**Target:** a no-cost portfolio/demo deployment of EDITION, not a production editorial service.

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
2. Sign in to [Render](https://render.com/).
3. In the Dashboard, select **New → Blueprint** and connect the GitHub repository `sharanyasharma8/edition-editorial-platform`.
4. Choose the branch containing `render.yaml`. Render reads the Blueprint and shows the single service it will create. Confirm it is named `edition-editorial-platform`, in **Singapore**, on the **Free** plan. It must not create a database, Key Value store, worker, or cron service.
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
- Render's Free plan is intended for exploration and hobby projects, not production applications. Check the current [Free instance documentation](https://render.com/docs/free) before deploying; limits can change.

## Moving beyond the free demo

To retain CMS content and uploads, you need durable PostgreSQL and object storage. To add persistent local files, workers, cron jobs, or always-on compute, paid service types/plans are required. Review the cost before adding them; this guide intentionally provisions none of them.

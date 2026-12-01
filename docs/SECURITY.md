# Security notes and deployment checklist

## Included safeguards

- HTTP-only, `SameSite=Lax` session cookie with an eight-hour expiry.
- Production requires `SESSION_SECRET` with at least 32 characters; the Render Blueprint generates it rather than committing a value.
- Production demo-auth credentials must be supplied explicitly. Local example passwords are no longer accepted as production fallbacks.
- DB-backed accounts use scrypt password hashes and timing-safe verification when `EDITION_USE_DB=true`.
- Public GraphQL content resolvers expose published stories only, with bounded request, page-size and search arguments.
- CMS routes enforce author ownership and editor-only publishing.
- Cookie-authenticated mutation routes check `Origin` against the canonical `NEXT_PUBLIC_SITE_URL`.
- Login and AI operations use rate limits. The Render Free demo intentionally uses a process-local fallback because it has one web instance and no Redis service; those counters reset when the process restarts and are not a production-grade shared limiter.
- Media uploads require editor permissions, have a 5 MB size cap, allow-list image types, and validate file signatures. Local reads accept only generated UUID filenames; metadata-write failures attempt to roll back the file or optional object-storage object.
- The optional FastAPI service requires a shared bearer token when deployed separately. It is not included in the one-service Render Free profile.
- Production responses include a restrictive Content Security Policy, HSTS, frame denial, MIME sniffing protection and a restrictive referrer policy.
- External AI processing is disabled by default. The Render Free profile uses deterministic in-app demo responses and makes no external model calls.

## Render Free demo security boundary

The root `render.yaml` creates one Singapore-region Free web service. Its explicit profile is a portfolio demo:

- `EDITION_USE_DB=false`: editorial content is read from the checked-in JSON seed, and CMS changes are written to local JSON files.
- `ENABLE_DEMO_AUTH=true`: login uses the two environment-configured demo accounts. Set unique, long editor and author passwords in the Render Blueprint creation flow; never share or commit them.
- `REDIS_URL` is unset: rate limiting uses process memory because this Blueprint runs one instance.
- `AI_PROVIDER=demo`: suggestions are deterministic and labelled as illustrative; there is no separate AI service or external provider.
- No Render Postgres, Key Value, cron job, worker, or persistent disk is created. No AWS account or AWS resource is required.

Render Free services have an ephemeral filesystem. Local CMS edits, revisions, media uploads, and upload manifests can disappear when the service spins down, restarts, or redeploys. The service may sleep after inactivity. Do not store real editorial content, user records, or irreplaceable media in this environment.

## Before using the application for real editorial work

1. Move to a paid or otherwise durable database and run Prisma migrations; do not rely on the local JSON store.
2. Use durable object storage for media and verify retention, access control, encryption, and backup policy.
3. Disable demo authentication and provision database-backed accounts with a reviewed onboarding process. Add MFA, password reset, invitations, and credential rotation.
4. Use a shared Redis-compatible service for distributed rate limiting if multiple instances are deployed.
5. Add durable scheduled publishing. Render cron jobs are separate billable services; the free Blueprint does not create one.
6. Review privacy, retention, data-processing terms, and editor training before enabling external model processing. External AI requires an operator-controlled flag and explicit per-request editor consent.
7. Complete dependency, container, security, privacy, accessibility, performance, and content-rights reviews. This repository does not claim to have completed a formal penetration test or WCAG conformance audit.

## Known boundaries

- The Render Free profile is not production-grade and is intentionally single-instance and non-durable.
- Free Render Postgres expires after 30 days; the Blueprint therefore does not create one. Free Key Value data is not persisted across restarts; the Blueprint does not create one.
- Scheduled stories are not automatically published by a background scheduler in the free profile.
- The optional S3 adapter remains in the application code for a future separately configured object-storage deployment, but no bucket, credentials, AWS infrastructure, or AWS deployment workflow is included in the Render profile.
- AI prompt-injection resistance and factual reliability require ongoing evaluation; model output is not automatically trustworthy.
- `/api/health/live` is a liveness check. `/api/health` reports the active profile and any dependencies intentionally skipped for the Render Free demo.

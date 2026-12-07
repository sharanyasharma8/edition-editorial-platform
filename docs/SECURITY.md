# Security notes and deployment checklist

## Included safeguards

- HTTP-only, `SameSite=Lax` session cookie with an eight-hour expiry.
- Production requires `SESSION_SECRET` with at least 32 characters; the Render Blueprint generates it rather than committing a value.
- Demo credentials are permitted only when `NODE_ENV` is not `production`. Production always rejects demo identities; database-backed authentication is required.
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

The root `render.yaml` creates one Singapore-region Free web service. It is a reader-facing portfolio preview only:

- `NODE_ENV=production` and `RENDER_FREE_DEMO=true`: local JSON may be used only for read-only sample-content delivery. Editorial write methods fail closed.
- Demo authentication is not enabled. The Blueprint contains no editor/author demo emails or passwords. `authenticateCredentials` rejects demo identities whenever `NODE_ENV=production`.
- No database is provisioned, so Studio login and editorial commands are unavailable in this profile. This is deliberate; do not add production demo accounts to bypass the missing identity store.
- `REDIS_URL` is unset: the reader preview does not provide production-grade shared rate limiting.
- `AI_PROVIDER=demo`: suggestions are deterministic and labelled as illustrative; there is no separate AI service or external provider.
- No Render Postgres, Key Value, cron job, worker, or persistent disk is created. No public editorial write access is provided.

The profile is safe only as a read-only preview. Do not store real editorial content, user records, or irreplaceable media in this environment.

## Before using the application for real editorial work

1. Move to a paid or otherwise durable database and run Prisma migrations; do not rely on the local JSON store.
2. Use durable object storage for media and verify retention, access control, encryption, and backup policy.
3. Provision database-backed accounts with a reviewed onboarding process. Demo authentication is already disabled in production. Add MFA, password reset, invitations, and credential rotation.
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

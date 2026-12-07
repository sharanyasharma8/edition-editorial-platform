# Security notes and deployment checklist

## Included safeguards

- HTTP-only, `SameSite=Lax` session cookie with an eight-hour expiry.
- Optional database-backed session revocation (`EDITION_SESSION_REVOCATION_ENABLED=true`) issues a random session ID stored in `UserSession`, checks active/unexpired state on every authenticated request, and revokes it during logout. The flag is off by default and refuses to run unless `EDITION_USE_DB=true`.
- Production requires `SESSION_SECRET` with at least 32 characters; the Render Blueprint generates it rather than committing a value.
- Demo credentials are permitted outside production. In production, demo authentication is allowed only when both `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true` identify the isolated Render Free portfolio profile. A normal production deployment must use database-backed accounts; production demo credentials have no hard-coded fallbacks.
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

The root `render.yaml` creates one Singapore-region Free web service. Its demo-auth exception is deliberately narrow:

- `NODE_ENV=production`, `RENDER_FREE_DEMO=true` and `ENABLE_DEMO_AUTH=true` are all required before demo identities are accepted.
- The Blueprint defines editor/author email addresses and prompts for unique passwords through private `sync: false` values. Production code has no example-password fallback. Never put the actual passwords in Git, issue comments, logs or screenshots.
- `EDITION_USE_DB=false`: this isolated portfolio profile uses local JSON storage. Studio edits, revisions and media uploads are ephemeral and can disappear on restart, spin-down or redeploy. Do not store important editorial data or real customer accounts here.
- A normal production deployment with `RENDER_FREE_DEMO` or `ENABLE_DEMO_AUTH` absent rejects demo identities. With `EDITION_USE_DB=true`, login uses database-backed scrypt password hashes and fails closed when the user store is unavailable.
- `REDIS_URL` is unset: rate limiting uses process memory in the single-instance demo and is not a production-grade distributed limiter.
- `AI_PROVIDER=demo`: suggestions are deterministic; no external provider is called.
- No Render Postgres, Key Value, cron job, worker or persistent disk is created. Scheduled stories do not publish automatically.

The deployment is suitable for a resettable portfolio demonstration, not durable editorial operations.

## Before using the application for real editorial work

1. Move to a paid or otherwise durable database and run Prisma migrations; do not rely on the local JSON store.
2. Use durable object storage for media and verify retention, access control, encryption, and backup policy.
3. Provision database-backed accounts with a reviewed onboarding process. Keep demo authentication restricted to the isolated Render Free profile. Use database-backed accounts elsewhere; after Flyway V2 has been explicitly adopted, enable `EDITION_SESSION_REVOCATION_ENABLED=true` to use revocable server-side session IDs. Add MFA, password reset, invitations, and credential rotation.
4. Use a shared Redis-compatible service for distributed rate limiting if multiple instances are deployed.
5. Add durable scheduled publishing. Render cron jobs are separate billable services; the free Blueprint does not create one.
6. Review privacy, retention, data-processing terms, and editor training before enabling external model processing. External AI requires an operator-controlled flag and explicit per-request editor consent.
7. Complete dependency, container, security, privacy, accessibility, performance, and content-rights reviews. This repository does not claim to have completed a formal penetration test or WCAG conformance audit.

## Known boundaries

- The Render Free profile is not production-grade and is intentionally single-instance and non-durable.
- Free Render Postgres expires after 30 days; the Blueprint therefore does not create one. Free Key Value data is not persisted across restarts; the Blueprint does not create one.
- Scheduled stories are not automatically published by a background scheduler in the free profile. The Java scheduler and outbox worker exist on the Edition 2.0 branch but are opt-in and not deployed on Render Free. Keep them disabled until Flyway V1–V9 are adopted on the durable target database and the Java worker deployment is operationally monitored.
- The optional S3 adapter remains in the application code for a future separately configured object-storage deployment, but no bucket, credentials, AWS infrastructure, or AWS deployment workflow is included in the Render profile.
- AI prompt-injection resistance and factual reliability require ongoing evaluation; model output is not automatically trustworthy.
- `/api/health/live` is a liveness check. `/api/health` reports the active profile and any dependencies intentionally skipped for the Render Free demo.


## Edition 2.0 session-revocation boundary

The existing eight-hour HTTP-only JWT remains the browser cookie. When
`EDITION_SESSION_REVOCATION_ENABLED=true`, the Next.js server creates a
cryptographically random session identifier, stores it in PostgreSQL
`UserSession`, and includes it as a signed JWT claim. Each `getSession()`
call confirms that the matching user/session row is present, unexpired and
not revoked. Logout marks the session row revoked before reporting success.
If the session store is unavailable, authenticated session lookup fails closed;
logout returns HTTP 503 if revocation cannot be confirmed.

The flag is disabled by default. It requires `EDITION_USE_DB=true` and the
Flyway `UserSession` table to have been explicitly adopted. Same-user re-login
revokes the previous browser session and links the replacement session to it;
logout revokes the current session. The implementation does not perform
sliding-expiry refresh or periodic background rotation. The Render Free demo
has no database, so it remains on the existing stateless demo-session profile.


## Edition 2.0 reader boundary

The Java public reader endpoints are read-only and return only the immutable
revision referenced by `Article.publishedRevisionId`. They include the
frozen author/byline fields and publication cache epoch. The Next.js reader
adapter is gated by `EDITION_JAVA_READER_ENABLED`, which defaults to false
and requires the durable PostgreSQL profile. Once enabled, Java read failures
fail closed rather than falling back to a mutable Prisma projection. Keep the
flag disabled until V1–V9 are adopted and reader/cache parity is verified on
the target data. The Render Free profile does not enable it.

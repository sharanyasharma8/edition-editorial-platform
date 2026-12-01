# Security notes and production checklist

## Included safeguards

- HTTP-only, `SameSite=Lax` session cookie with an eight-hour expiry.
- Production requires `SESSION_SECRET` with at least 32 characters.
- DB-backed accounts use scrypt password hashes and timing-safe verification.
- Public GraphQL content resolvers expose published stories only, with per-client rate limits and bounded request, page-size and search arguments.
- CMS routes enforce author ownership and editor-only publishing.
- Cookie-authenticated mutation routes check `Origin` against `NEXT_PUBLIC_SITE_URL`.
- Login and AI operations use Redis-backed fixed-window limits. In production, a missing/unavailable Redis rate limiter fails closed; local process-level fallback is limited to development and explicit demo-auth environments.
- Media uploads require editor permissions, have a 5 MB size cap, allow-list image types, and validate file signatures. Article image URLs are restricted to the dynamic local-media handler and supported HTTPS image/CDN hosts. Local reads accept only generated UUID filenames; metadata-write failures attempt to roll back the file or S3 object.
- The FastAPI service requires a shared bearer token in production and is not exposed through the public ALB.
- Production responses include a restrictive Content Security Policy, HSTS, frame denial, MIME sniffing protection and a restrictive referrer policy.
- The AWS stack associates a WAF Web ACL with the public ALB (managed common, known-bad-input and SQL injection rules plus an IP rate limit). The common-rule body-size subrule is configured to Count because legitimate 5 MB media uploads exceed WAF's body-inspection window; the application remains responsible for the 5 MB limit, MIME allow-list and binary signature checks.
- S3 media storage is private by default; CloudFront uses Origin Access Control.

## Before any public production deployment

1. Use the generated Secrets Manager values for `SESSION_SECRET`, `CRON_SECRET`, `AI_SERVICE_TOKEN`, database credentials and initial user credentials. Keep Terraform state encrypted, versioned, access-restricted and confidential because it contains generated secret values. Never use the local Compose defaults.
2. Use HTTPS with an ACM certificate and a custom domain. Set `NEXT_PUBLIC_SITE_URL` to the canonical HTTPS origin.
3. Disable public demo authentication. In DB mode, provision initial editor/admin accounts through a controlled bootstrap procedure and rotate their passwords after handoff.
4. Keep the application behind the ALB; the client-address helper uses the rightmost `x-forwarded-for` entry that the ALB appends. Do not expose the task directly or insert an untrusted proxy after the ALB.
5. Set restrictive S3 bucket policy, CloudFront OAC, encryption and lifecycle rules. Confirm legal rights/credits for every image.
6. Configure database backups, point-in-time recovery, Redis authentication/TLS, secret rotation and least-privilege IAM.
7. Keep the ALB WAF enabled, tune managed-rule false positives from staging logs/metrics, and monitor auth failures, WAF blocks, 4xx/5xx, latency, scheduler failures and AI-provider spend.
8. External AI processing is disabled by default. Enabling provider-backed AI requires an authorized editor/admin, an operator-controlled `AI_EXTERNAL_PROCESSING_ENABLED=true` policy flag, a configured provider and explicit per-request editor consent. The service gates both embeddings and generation on both controls. Review privacy, retention, data-processing terms and editor training before enabling it; demo mode makes no external model call.
9. Perform dependency, container and penetration testing. This repository does not claim to have completed a formal security assessment.

## Known boundaries

- Local JSON mode and its process-local rate-limit fallback are single-instance demo conveniences, not durable production services. Do not enable `ENABLE_DEMO_AUTH` in public production.
- Initial editor/author credentials are generated and stored in Secrets Manager, then seeded as scrypt password hashes on first account creation. Repeat deployments preserve existing password hashes. Password reset, MFA, invitations and ongoing identity lifecycle still need a separate controlled procedure or implementation.
- AI prompt-injection resistance and factual reliability require ongoing red-team evaluation; model output is not automatically trustworthy.
- `/api/health/live` is a liveness check; `/api/health` requires durable PostgreSQL, Redis and the configured AI sidecar for production readiness. Local JSON demo mode may omit PostgreSQL/Redis. Private draft previews require an authenticated owner/editor session and carry `noindex` metadata.

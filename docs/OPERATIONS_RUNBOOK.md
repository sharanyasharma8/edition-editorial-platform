# EDITION operational runbook

This runbook separates existing demo operation from the planned durable editorial deployment. Do not use the Render Free profile for important editorial content.

## Service profiles

| Profile | Persistence | Background jobs | Intended use |
|---|---|---|---|
| Local JSON | Local files | No durable scheduler | Development only; read-only seed content may also be used during Next.js static build generation |
| Render Free demo | Ephemeral local filesystem | No worker/cron | Public product preview only; explicit `RENDER_FREE_DEMO=true` profile |
| Docker Compose PostgreSQL profile | Local PostgreSQL/Redis volumes | Existing protected scheduled-publish route only when invoked | Local integration testing |
| Target durable profile | Managed PostgreSQL, object storage and shared cache | Java PostgreSQL-backed scheduler and outbox/cache-epoch workers | Implemented and PostgreSQL-CI verified in main; opt-in and not yet deployed or operationally rehearsed |

## Local application checks

Web application:

The repository layer permits local JSON only during development or when the explicit Render Free demo profile is enabled. During `next build`, read-only static generation may read seed JSON as build input; write operations do not inherit this allowance. A normal production runtime must set `EDITION_USE_DB=true` and a valid `DATABASE_URL`. Otherwise startup/request-time repository access fails closed rather than switching to local files.

```bash
npm ci
npm run typecheck
npm run lint
npm test
npm run build
```

AI service:

```bash
cd services/ai
python -m venv .venv
# Activate the environment, then:
pip install -r requirements.txt
pytest -q
python evaluate.py
```

Java bootstrap:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify
```

PostgreSQL Flyway clean-schema smoke test:

```bash
docker compose up -d db
docker compose exec -T db createdb -U edition edition_java_test
export EDITION_DATABASE_URL=jdbc:postgresql://localhost:5432/edition_java_test
export EDITION_DATABASE_USERNAME=edition
export EDITION_DATABASE_PASSWORD=local-compose-password
mvn -B -ntp -f services/editorial-api/pom.xml -Dedition.postgres.integration=true verify
```

The Java service exposes private BFF-authenticated create-draft, revision-save and editorial-workflow commands, plus public immutable reader endpoints. The server-only Next.js clients derive the actor from the current session and Java rechecks membership/assignment in PostgreSQL. Existing browser-facing CMS routes do not call those clients; Prisma remains the sole active application writer and reader in the deployed demo. Do not enable Flyway on a populated application database without following the migration guide.

The PostgreSQL scheduler and outbox/cache-epoch workers are implemented and tested but disabled by default. In a durable Java deployment they are enabled only with `EDITION_WORKERS_ENABLED=true` after V1–V11 adoption, persistent database readiness, monitored lease/backlog behavior and a tested recovery procedure. Keep the flag false in the Render Free demo.

## Readiness and liveness

- Next.js liveness: `GET /api/health/live`.
- Next.js readiness: `GET /api/health`. A Render Free demo response may list intentionally skipped dependencies; it must not be mistaken for a durable profile.
- Java liveness: `GET /actuator/health/liveness` or `GET /v1/health`.
- Java readiness: `GET /actuator/health/readiness`. It includes the configured datasource when a DB URL is supplied.

Liveness should remain independent of PostgreSQL. Readiness should fail when a required production dependency is unavailable.

## PostgreSQL backup and recovery

Not yet experimentally verified for this repository. Before using durable editorial data:

1. Configure automated PostgreSQL backups and point-in-time recovery according to the chosen managed service.
2. Record retention, encryption, access policy and recovery-point objective.
3. Before every schema-changing release, take an on-demand backup and note the database migration version.
4. Restore a backup into an isolated database on a repeatable schedule.
5. Run table counts, relation checks and SHA-256 reconciliation after restore.
6. Start the application against the restored database and test both publication reader flows and authenticated CMS workflows.
7. Record observed restore duration and data-loss window; do not publish RTO/RPO claims before a rehearsal.

Never test destructive migration or restore operations against the only copy of live content.

## Database migration

Use the database migration guide (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/DATABASE_MIGRATION.md). Flyway is disabled by default in the Java bootstrap. The populated-database baseline path is explicit; the clean-database integration test does not prove a baseline against production data.

## Failure response

| Failure | Immediate safe response | Recovery evidence required |
|---|---|---|
| PostgreSQL unavailable | Keep editorial commands unavailable; do not fall back to JSON; retain reader delivery only if its published read path is known safe | DB health restored, transaction retry/idempotency checks, reader/CMS smoke |
| Java API unavailable | Next BFF returns a stable 503; do not write to Prisma as an automatic fallback after cutover | Service recovery, queued retry/replay, no lost or duplicate commands |
| Worker crash | Let durable lease expire; retry idempotently; do not mark a job complete before the publish transaction commits | One published revision, one audit transition and deduplicated event |
| Outbox backlog | Alert on oldest event age and backlog size; restart/scale consumer within DB connection budget | Events delivered, duplicates harmless, no lost cursor/lease |
| Redis unavailable | Serve safe published origin reads; production rate limiting must fail closed or use an explicitly designed shared fallback | Cache/rate-limit recovery, no private-response cache leakage |
| Media metadata write fails | Compensate uploaded object where possible; record orphan cleanup task if compensation fails | Asset metadata/object parity and correct alt/credit preservation |
| Cache invalidation fails | Do not assume the page is fresh; retry from durable outbox after cutover | Article, homepage, category, tag and author views refreshed |
| AI provider timeout/malformed response | Do not publish or auto-apply; return explicit unavailable/invalid response | Human-reviewed retry; provider failure recorded without draft leakage |
| Migration interrupted | Stop further rollout; inspect Flyway history and schema state; restore or apply a reviewed forward repair | Migration checks, row count/hash reconciliation and end-to-end smoke |

The Java scheduler and outbox/cache-epoch consumer are now implemented and covered by PostgreSQL integration tests, but remain opt-in (`EDITION_WORKERS_ENABLED=false` by default) and are not deployed in the Render Free profile. The current Next.js reader/cache path has not yet adopted the publication epoch as its sole invalidation cursor. A media-orphan queue and a general durable cache-retry loop remain unimplemented; those media and downstream cache operations need separate production-ready designs and operational evidence.

## Release gate

A release that claims durable editorial operation must include:
- green web, Java, Python and cross-service CI;
- PostgreSQL clean install and populated baseline evidence;
- before/after reconciliation reports;
- authorization, concurrency, scheduler crash and duplicate-consumer tests;
- backup restore and migration interruption rehearsal;
- API contract and compatibility checks;
- security/privacy review and operational smoke tests;
- a clear deployed commit, database version and service-health evidence.

A passing compile or demo deployment alone is not production readiness.


## Java internal service-key configuration

For a durable profile only, generate at least 32 cryptographically random bytes and Base64-encode them. Provide the exact same value to:
- Next.js: `EDITION_BFF_HMAC_SECRET_BASE64`
- Java: `EDITION_SERVICE_AUTH_SECRET_BASE64`

Keep the values in each platform's secret manager. Never print them in build logs, health endpoints or exception traces. Require HTTPS for the production BFF-to-Java hop. The Render Free demo does not deploy Java and must not receive this key.

The Next.js BFF helper issues a 45-second, one-use request token and fetches Java with `no-store`, redirects disabled and a five-second timeout. Java rejects a replayed `jti`. A missing key disables the internal command endpoint by failing closed. Rotation requires coordinated deployment of both services; rotate by deploying the new shared key to both sides in one maintenance window, then invalidate the prior key.

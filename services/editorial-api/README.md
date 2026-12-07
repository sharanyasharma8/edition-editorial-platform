# EDITION Editorial API

**Current stage:** read-only Spring Boot bootstrap and legacy-schema Flyway foundation.

This service is the planned home of the editorial modular monolith. It does **not** yet expose article, publication, identity, workflow, revision, media or scheduling commands. It therefore does not write editorial rows and cannot conflict with the existing Prisma writer. Until a separately reviewed cutover, the existing Next.js/Prisma application remains the active writer.

## Runtime

- Java 21
- Spring Boot 4.2.0
- Spring MVC and Actuator
- JDBC and PostgreSQL
- Flyway migrations
- JUnit 5 / Spring MVC tests

The service exposes:
- `GET /v1/health`: process liveness only.
- `GET /v1/info`: non-sensitive service metadata.
- `GET /actuator/health/liveness`: process probe.
- `GET /actuator/health/readiness`: readiness probe including PostgreSQL connectivity.

The OpenAPI contract for the two `/v1` endpoints is `src/main/resources/openapi/editorial-api-v1.yaml`. No editorial API contract is published until the command/query ownership boundary and identity model have been implemented.

## Build and test

From the repository root:

```bash
mvn -B -ntp -f services/editorial-api/pom.xml verify
```

This runs the H2-backed service tests. The PostgreSQL clean-database migration test is opt-in:

```bash
docker compose up -d db
docker compose exec -T db createdb -U edition edition_java_test

# PowerShell: set these values with $env:... before running Maven.
export EDITION_DATABASE_URL=jdbc:postgresql://localhost:5432/edition_java_test
export EDITION_DATABASE_USERNAME=edition
export EDITION_DATABASE_PASSWORD=edition_local_pw

mvn -B -ntp -f services/editorial-api/pom.xml -Dedition.postgres.integration=true verify
```

Use a disposable empty database for that integration test. It applies the Flyway V1 migration and verifies the six legacy tables and TEXT article identifiers.

## Database ownership and migration safety

`V1__adopt_prisma_legacy_schema.sql` creates the effective legacy schema on a **clean** database. It preserves the existing table names, relationship keys, CUID-compatible TEXT identifiers, current enums and media metadata columns.

Flyway is deliberately disabled by default (`EDITION_FLYWAY_ENABLED=false`). This prevents an application start from silently changing a database that is still managed by Prisma.

For a clean database, opt in explicitly:

```bash
EDITION_FLYWAY_ENABLED=true \
EDITION_DATABASE_URL=jdbc:postgresql://localhost:5432/edition_java_test \
EDITION_DATABASE_USERNAME=edition \
EDITION_DATABASE_PASSWORD=... \
mvn -f services/editorial-api/pom.xml spring-boot:run
```

For an existing populated Prisma database, **do not run V1 against its existing tables**. Take a verified backup, run the schema preflight and reconciliation procedure in [the database migration guide](../../docs/DATABASE_MIGRATION.md), and explicitly baseline Flyway at version 1 using the Flyway CLI configured with the same URL, schema and migration location. `baseline-on-migrate` remains false by design.

No live or populated database was available to this change. No production baseline, row-count reconciliation, data migration or restore test is claimed.

## Ownership rule

There must be exactly one active editorial writer at a time. During this bootstrap:
1. Next.js/Prisma remains the sole active writer.
2. Java is read-only and exposes only operational endpoints.
3. Prisma migrations remain the active deployment mechanism for the existing application.
4. Java command endpoints and Flyway schema evolution can be enabled only after schema parity, authorization parity, full-revision persistence, reconciliation and a tested cutover/rollback plan.
5. Once Java owns commands, Next.js must call Java through an authenticated BFF boundary. Prisma writes and Prisma migration deployment must be removed in the same controlled cutover.

Do not enable Flyway against the existing application database merely to make the new service start.

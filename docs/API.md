# EDITION API notes

## GraphQL

Endpoint: `GET|POST /api/graphql`

Reader-facing schema:

```graphql
query HomeFeed($brand: String!, $limit: Int!) {
  articles(brand: $brand, limit: $limit) {
    id slug brand title dek category tags heroImage heroAlt imageCredit
    author { name slug role avatar }
    publishedAt readMinutes featured status
  }
}
```

`articles` intentionally has no `status` filter. Every GraphQL content resolver requests `PUBLISHED`, preventing draft/review/scheduled editorial content from leaking through the public query surface. Public requests are limited to 120 per minute per client, request sizes are bounded, page sizes are clamped to 1–48, and search terms are capped at 120 characters. Studio mutations stay in the authenticated REST API.

## REST

| Method | Path | Access | Purpose |
|---|---|---|---|
| POST | `/api/auth/login` | Public, rate limited | Authenticate configured or persisted account |
| POST | `/api/auth/logout` | Session + same-origin | Clear session cookie |
| GET | `/api/cms/articles` | Session | List all stories for editors; own stories for authors |
| POST | `/api/cms/articles` | Session + same-origin | Create draft/review story |
| PATCH | `/api/cms/articles/:id` | Owner or editor + same-origin | Update story and create a version snapshot |
| POST | `/api/cms/articles/:id/publish` | Editor/admin + same-origin | Publish a story |
| GET | `/api/cms/articles/:id/versions` | Owner or editor | Read version history |
| GET | `/studio/stories/:id/preview` | Owner or editor session | Render a private, noindex preview of an unpublished story |
| GET/POST | `/api/cms/media` | Session; editor for upload | Browse/upload editorial media and persist asset metadata |
| GET | `/api/media/:filename` | Public immutable asset URL | Serve validated local uploads from the runtime volume |
| POST | `/api/assistant` | Session + same-origin + quota | Request structured editorial suggestions |
| POST | `/api/assistant/stream` | Session + same-origin + quota | Stream an editorial note |
| POST | `/api/internal/publish-scheduled` | `CRON_SECRET` bearer | Promote due stories |
| GET | `/api/health` | Public | Readiness check for configured PostgreSQL and Redis dependencies |
| GET | `/api/health/live` | Public | Process liveness check |
| GET | `/robots.txt`, `/sitemap.xml` | Public | Search discovery metadata; studio and API routes are disallowed |

## Error contract

Validation errors use HTTP 400 with a stable `error` message and, where relevant, Zod field details. Missing authentication returns 401; insufficient permission or invalid origin returns 403; rate limiting returns 429 with `Retry-After`; unavailable dependencies return 503. Clients should treat error text as user-facing guidance, not as a machine-readable code.


## Java editorial API migration boundary

The new Java module currently publishes only operational endpoints. Its OpenAPI 3.1 contract is maintained at `services/editorial-api/src/main/resources/openapi/editorial-api-v1.yaml`.

| Method | Path | Purpose | Current authority |
|---|---|---|---|
| GET | `/v1/health` | Java process liveness | Spring Boot bootstrap |
| GET | `/v1/info` | Non-sensitive service metadata | Spring Boot bootstrap |
| GET | `/actuator/health/liveness` | Liveness probe | Spring Boot Actuator |
| GET | `/actuator/health/readiness` | Configured dependency readiness | Spring Boot Actuator |

The Java module now contains an internal ArticleRevisionCommandService, a pure editorial workflow policy and a daylight-saving-safe publication time resolver. These are not HTTP routes and cannot be called by the Next.js BFF yet. The active Next.js/Prisma API remains the only application write path.

Java internal workflow decisions use a stable WorkflowErrorCode enum, including membership, ownership, revision, concurrency, idempotency, timezone and content errors. No Java REST error envelope or generated TypeScript client is exposed yet. The legacy REST handlers still use the existing human-readable error contract.

Before any BFF route is delegated to Java, the repository still needs short-lived Next-to-Java service authentication with issuer, audience, expiry and replay checks; a verified principal adapter deriving permissions from stored memberships; REST command endpoints with stable error envelopes and OpenAPI; generated or contract-validated TypeScript client types; and end-to-end tests preserving cookie, logout/revocation, CSRF, origin and rate-limit guarantees. Browser-supplied user IDs, roles and publication permissions must never be trusted.

Do not configure both systems to write the same records.


## Java internal editorial command

The OpenAPI 3.1 source of truth is `services/editorial-api/src/main/resources/openapi/editorial-api-v1.yaml`. It documents the private revision-save operation and its typed request, response and error schemas. TypeScript types are generated from this contract by `npm run generate:editorial-api`; `predev`, `pretypecheck` and `prebuild` run generation automatically. The generated declaration is intentionally ignored by Git because it is a reproducible build artifact.

| Method | Path | Authentication | Purpose |
|---|---|---|---|
| POST | `/internal/v1/publications/:publicationId/articles/:articleId/revisions` | Single-use short-lived BFF HS256 token | Save complete immutable draft revision |

The service token is limited to 60 seconds, bound to issuer and audience, has the `editorial:write` scope, and includes a one-time `jti`. Java stores the `jti` in PostgreSQL and rejects duplicate use. Its subject is taken only from the verified signature; publication role and article assignment are read from stored membership records.

Java errors use `{ code, message, requestId }` with stable machine-readable codes. The Next.js server-only client maps these to `JavaEditorialApiError`. The helper is not yet called by the existing editor routes; do not perform dual writes.

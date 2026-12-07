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

The Java module retains separate operational endpoints and private BFF-only revision and editorial workflow commands. The OpenAPI 3.1 source of truth is `services/editorial-api/src/main/resources/openapi/editorial-api-v1.yaml`.

| Method | Path | Access | Purpose |
|---|---|---|---|
| GET | `/v1/health` | Public operational endpoint | Java process liveness |
| GET | `/v1/info` | Public operational endpoint | Non-sensitive service metadata |
| GET | `/actuator/health/liveness` | Public probe | Process liveness |
| GET | `/actuator/health/readiness` | Public probe | Configured dependency readiness |
| POST | `/internal/v1/publications/:publicationId/articles` | Single-use signed server-to-server BFF token | Create an unpublished draft and its first immutable revision |
| POST | `/internal/v1/publications/:publicationId/articles/:articleId/revisions` | Single-use signed server-to-server BFF token | Save one complete immutable draft revision |
| POST | `/internal/v1/publications/:publicationId/articles/:articleId/workflow` | Single-use signed server-to-server BFF token | Submit, review, approve/reject, publish, schedule/cancel, unpublish, archive or restore |
| GET | `/public/v1/publications/:publicationSlug/articles` | Public read-only | List exact immutable published revisions |
| GET | `/public/v1/publications/:publicationSlug/articles/:articleSlug` | Public read-only | Read one exact immutable published revision |

The private endpoint is protected by an HS256 service token with exact issuer/audience/scope validation, a maximum 60-second lifetime and a unique `jti` persisted once in PostgreSQL. The subject comes from the verified signature only. Java loads the publication's organization and checks active organization/publication membership and the author's explicit article assignment from PostgreSQL; browser-supplied user IDs, roles and organization IDs are not trusted.

The server-only Next.js helpers in `src/lib/java-editorial-client.ts` call `getSession()` internally, derive the actor from that session, create short-lived single-use service tokens, require HTTPS outside local development, and use no-store requests with redirects disabled and a timeout. Their generated request/response types come from the OpenAPI contract through `npm run generate:editorial-api`. They are implemented but are not yet wired into the existing browser-facing CMS routes.

The helper is not yet called by the existing CMS routes or editor UI. Next.js/Prisma remains the sole active writer and the existing GraphQL/read/search paths remain on Prisma. Do not enable both writers.


### Private create-draft command

| Method | Path | Authentication | Purpose |
|---|---|---|---|
| POST | `/internal/v1/publications/:publicationId/articles` | Single-use signed BFF HS256 token | Create a new unpublished draft and its first immutable revision |

The create command requires an active organization/publication membership and
a client-generated idempotency key. It creates the article, initial immutable
revision, an explicit primary-author assignment for author-created stories,
audit event and outbox event in one PostgreSQL transaction. It always creates
a DRAFT; the new article cannot become public until the separate review and
human-approval workflow succeeds. The server-only helper
`createDraftArticleInJava` exists but is not wired into current CMS routes.

### Private editorial workflow command

| Method | Path | Authentication | Purpose |
|---|---|---|---|
| POST | `/internal/v1/publications/:publicationId/articles/:articleId/workflow` | Single-use signed BFF HS256 token | Submit/review/approve/reject/publish/schedule/cancel/unpublish/archive/restore |

The endpoint derives the actor from the token subject. It does not accept a
browser-supplied user ID, role or organization. PostgreSQL is authoritative for
active membership, assignment, revision pointers and aggregate version.
Every transition records its human decision when applicable, audit event,
outbox event and idempotent response in one transaction. `PUBLISH_NOW` and
`SCHEDULE` require the latest explicit human approval for the exact current
revision. Scheduled completion is a worker-only operation, not a BFF action.

## Java public reader API

| Method | Path | Authentication | Purpose |
|---|---|---|---|
| GET | `/public/v1/publications/:publicationSlug/articles` | Public read-only | List published immutable revisions; optional category, tag, q and limit filters |
| GET | `/public/v1/publications/:publicationSlug/articles/:articleSlug` | Public read-only | Read one exact published immutable revision |

These queries join `Article.publishedRevisionId` to `ArticleRevision.id`.
They never resolve reader content from the mutable current revision or the
legacy Article projection. The author/byline is read from the revision's
frozen snapshot. List results include `publicationEpoch`, the durable
`PublicationCacheEpoch.epoch` used by downstream cache invalidation.

Next.js has a server-only adapter behind
`EDITION_JAVA_READER_ENABLED=true`. It defaults off and requires
`EDITION_USE_DB=true` plus the Java service URL. When enabled, Java read
errors fail closed and do not fall back to Prisma. The Render Free profile
remains on its current read path. The switch must remain off until V1–V9
are adopted on the target database, the Java service is deployed and healthy,
and public GraphQL/article/search/sitemap parity plus cache invalidation are
independently verified.

## Java internal editorial command

The OpenAPI 3.1 source of truth is `services/editorial-api/src/main/resources/openapi/editorial-api-v1.yaml`. It documents the private revision-save operation and its typed request, response and error schemas. TypeScript types are generated from this contract by `npm run generate:editorial-api`; `predev`, `pretypecheck` and `prebuild` run generation automatically. The generated declaration is intentionally ignored by Git because it is a reproducible build artifact.

| Method | Path | Authentication | Purpose |
|---|---|---|---|
| POST | `/internal/v1/publications/:publicationId/articles/:articleId/revisions` | Single-use short-lived BFF HS256 token | Save complete immutable draft revision |

The service token is limited to 60 seconds, bound to issuer and audience, has the `editorial:write` scope, and includes a one-time `jti`. Java stores the `jti` in PostgreSQL and rejects duplicate use. Its subject is taken only from the verified signature; publication role and article assignment are read from stored membership records.

Java errors use `{ code, message, requestId }` with stable machine-readable codes. The Next.js server-only client maps these to `JavaEditorialApiError`. The helper is not yet called by the existing editor routes; do not perform dual writes.

-- Expand the legacy-compatible schema with tenant, revision and delivery invariants.
-- This migration is additive. Legacy row identifiers and ArticleVersion history are retained.
-- Existing scheduledAt values remain TIMESTAMP WITHOUT TIME ZONE; their timezone is unknown.
-- Legacy scheduled rows are therefore not auto-enqueued or assigned a scheduled revision.
-- Java must require explicit re-approval and an IANA timezone before it schedules them.

CREATE TYPE "OrganizationRole" AS ENUM ('OWNER', 'ADMIN', 'MEMBER');
CREATE TYPE "PublicationRole" AS ENUM ('AUTHOR', 'EDITOR', 'ADMIN');
CREATE TYPE "MembershipStatus" AS ENUM ('ACTIVE', 'INVITED', 'SUSPENDED');
-- Add the lifecycle state without changing any legacy row values.
ALTER TYPE "ArticleStatus" ADD VALUE 'ARCHIVED';
CREATE TYPE "RevisionDecision" AS ENUM ('APPROVED', 'REJECTED', 'CHANGES_REQUESTED');
CREATE TYPE "ApprovalSource" AS ENUM ('HUMAN', 'LEGACY_PUBLISHED_STATE');
CREATE TYPE "ScheduledJobStatus" AS ENUM (
    'READY', 'LEASED', 'RETRY', 'PUBLISHED', 'DEAD_LETTER', 'CANCELLED', 'REQUIRES_REVIEW'
);
CREATE TYPE "OutboxStatus" AS ENUM ('PENDING', 'LEASED', 'DELIVERED', 'DEAD_LETTER');

CREATE TABLE "Organization" (
    "id" TEXT NOT NULL,
    "slug" TEXT NOT NULL,
    "name" TEXT NOT NULL,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "Organization_pkey" PRIMARY KEY ("id")
);
CREATE UNIQUE INDEX "Organization_slug_key" ON "Organization"("slug");

-- The two existing publication identities remain under one legacy organization.
INSERT INTO "Organization" ("id", "slug", "name")
VALUES ('org_legacy_edition', 'edition-legacy', 'EDITION Legacy Organization');

ALTER TABLE "Publication"
    ADD COLUMN "organizationId" TEXT,
    ADD COLUMN "timeZone" VARCHAR(64) NOT NULL DEFAULT 'UTC',
    ADD COLUMN "timeZoneConfirmedAt" TIMESTAMPTZ;

-- UTC is only a safe migration placeholder. NULL confirmation explicitly prevents
-- the Java scheduler from assuming this is the publication's intended local zone.

UPDATE "Publication"
SET "organizationId" = 'org_legacy_edition'
WHERE "organizationId" IS NULL;

ALTER TABLE "Publication"
    ALTER COLUMN "organizationId" SET NOT NULL;

ALTER TABLE "Publication"
    ADD CONSTRAINT "Publication_organizationId_fkey"
    FOREIGN KEY ("organizationId") REFERENCES "Organization"("id")
    ON DELETE RESTRICT ON UPDATE CASCADE;

CREATE UNIQUE INDEX "Publication_organizationId_id_key"
    ON "Publication"("organizationId", "id");

CREATE TABLE "OrganizationMembership" (
    "id" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "userId" TEXT NOT NULL,
    "role" "OrganizationRole" NOT NULL DEFAULT 'MEMBER',
    "status" "MembershipStatus" NOT NULL DEFAULT 'ACTIVE',
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updatedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "OrganizationMembership_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "OrganizationMembership_org_user_key" UNIQUE ("organizationId", "userId"),
    CONSTRAINT "OrganizationMembership_organization_fkey"
        FOREIGN KEY ("organizationId") REFERENCES "Organization"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "OrganizationMembership_user_fkey"
        FOREIGN KEY ("userId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE
);

-- A legacy ADMIN maps to an organization ADMIN. AUTHOR and EDITOR become generic
-- organization members; their precise rights are preserved in per-publication rows.
INSERT INTO "OrganizationMembership" (
    "id", "organizationId", "userId", "role", "status"
)
SELECT
    'orgmem_legacy_' || md5(u."id" || ':' || o."id"),
    o."id",
    u."id",
    CASE WHEN u."role" = 'ADMIN' THEN 'ADMIN'::"OrganizationRole"
         ELSE 'MEMBER'::"OrganizationRole" END,
    'ACTIVE'
FROM "User" u
CROSS JOIN "Organization" o;

CREATE INDEX "OrganizationMembership_user_status_idx"
    ON "OrganizationMembership"("userId", "status");

CREATE TABLE "PublicationMembership" (
    "id" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "publicationId" TEXT NOT NULL,
    "userId" TEXT NOT NULL,
    "role" "PublicationRole" NOT NULL,
    "status" "MembershipStatus" NOT NULL DEFAULT 'ACTIVE',
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updatedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "PublicationMembership_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "PublicationMembership_user_publication_key" UNIQUE ("userId", "publicationId"),
    CONSTRAINT "PublicationMembership_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "PublicationMembership_user_fkey"
        FOREIGN KEY ("userId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE
);

-- Preserve existing global role behaviour as an explicit per-publication membership.
-- This is a compatibility bootstrap, not a claim that legacy role assignments were
-- independently reviewed for each tenant. Remove/restrict memberships before go-live.
INSERT INTO "PublicationMembership" (
    "id", "organizationId", "publicationId", "userId", "role", "status"
)
SELECT
    'mem_legacy_' || md5(u."id" || ':' || p."id"),
    p."organizationId",
    p."id",
    u."id",
    u."role"::text::"PublicationRole",
    'ACTIVE'
FROM "User" u
CROSS JOIN "Publication" p
WHERE u."role" IN ('EDITOR', 'ADMIN');

CREATE INDEX "PublicationMembership_user_status_idx"
    ON "PublicationMembership"("userId", "status");
CREATE INDEX "PublicationMembership_publication_role_idx"
    ON "PublicationMembership"("publicationId", "role", "status");

CREATE TABLE "PublicationInvitation" (
    "id" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "publicationId" TEXT NOT NULL,
    "email" TEXT NOT NULL,
    "role" "PublicationRole" NOT NULL,
    "tokenHash" VARCHAR(128) NOT NULL,
    "invitedByUserId" TEXT NOT NULL,
    "expiresAt" TIMESTAMPTZ NOT NULL,
    "acceptedAt" TIMESTAMPTZ,
    "revokedAt" TIMESTAMPTZ,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "PublicationInvitation_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "PublicationInvitation_tokenHash_key" UNIQUE ("tokenHash"),
    CONSTRAINT "PublicationInvitation_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "PublicationInvitation_invitedBy_fkey"
        FOREIGN KEY ("invitedByUserId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "PublicationInvitation_expiry_check" CHECK ("expiresAt" > "createdAt")
);
CREATE INDEX "PublicationInvitation_pending_idx"
    ON "PublicationInvitation"("publicationId", "email", "expiresAt")
    WHERE "acceptedAt" IS NULL AND "revokedAt" IS NULL;

-- New Java-issued sessions will register a jti here. Existing stateless Next.js
-- sessions do not contain a revocation identifier and are not silently upgraded.
CREATE TABLE "UserSession" (
    "id" TEXT NOT NULL,
    "userId" TEXT NOT NULL,
    "expiresAt" TIMESTAMPTZ NOT NULL,
    "revokedAt" TIMESTAMPTZ,
    "rotatedFromSessionId" TEXT,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "lastSeenAt" TIMESTAMPTZ,
    CONSTRAINT "UserSession_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "UserSession_user_fkey"
        FOREIGN KEY ("userId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "UserSession_rotation_fkey"
        FOREIGN KEY ("rotatedFromSessionId") REFERENCES "UserSession"("id")
        ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT "UserSession_expiry_check" CHECK ("expiresAt" > "createdAt")
);
CREATE INDEX "UserSession_user_expiry_idx" ON "UserSession"("userId", "expiresAt");
CREATE INDEX "UserSession_active_idx" ON "UserSession"("expiresAt")
    WHERE "revokedAt" IS NULL;

-- A revision stores every field that can affect the published article. Content rows
-- are immutable; review decisions and publication pointers are stored separately.
CREATE TABLE "ArticleRevision" (
    "id" TEXT NOT NULL,
    "articleId" TEXT NOT NULL,
    "revisionNumber" INTEGER NOT NULL,
    "slug" TEXT NOT NULL,
    "title" TEXT NOT NULL,
    "dek" TEXT NOT NULL,
    "category" TEXT NOT NULL,
    "tags" TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    "body" TEXT NOT NULL,
    "heroImage" TEXT NOT NULL,
    "heroAlt" TEXT NOT NULL,
    "imageCredit" TEXT NOT NULL,
    "galleryImages" JSONB NOT NULL DEFAULT '[]',
    "readMinutes" INTEGER NOT NULL DEFAULT 1,
    "featured" BOOLEAN NOT NULL DEFAULT false,
    "seoMetadata" JSONB NOT NULL DEFAULT '{}',
    "contentFormatVersion" SMALLINT NOT NULL DEFAULT 1,
    "contentHash" CHAR(64),
    "authorId" TEXT NOT NULL,
    "createdByUserId" TEXT,
    "createdByLabel" TEXT NOT NULL,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "ArticleRevision_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "ArticleRevision_article_revisionNumber_key" UNIQUE ("articleId", "revisionNumber"),
    CONSTRAINT "ArticleRevision_article_id_key" UNIQUE ("articleId", "id"),
    CONSTRAINT "ArticleRevision_article_fkey"
        FOREIGN KEY ("articleId") REFERENCES "Article"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ArticleRevision_author_fkey"
        FOREIGN KEY ("authorId") REFERENCES "Author"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ArticleRevision_createdBy_fkey"
        FOREIGN KEY ("createdByUserId") REFERENCES "User"("id")
        ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT "ArticleRevision_revisionNumber_check" CHECK ("revisionNumber" > 0),
    CONSTRAINT "ArticleRevision_formatVersion_check" CHECK ("contentFormatVersion" > 0),
    CONSTRAINT "ArticleRevision_contentHash_check"
        CHECK ("contentHash" IS NULL OR "contentHash" ~ '^[0-9a-f]{64}$'),
    CONSTRAINT "ArticleRevision_gallery_array_check"
        CHECK (jsonb_typeof("galleryImages") = 'array'),
    CONSTRAINT "ArticleRevision_seo_object_check"
        CHECK (jsonb_typeof("seoMetadata") = 'object')
);

ALTER TABLE "Article"
    ADD COLUMN "aggregateVersion" BIGINT NOT NULL DEFAULT 1,
    ADD COLUMN "currentRevisionId" TEXT,
    ADD COLUMN "publishedRevisionId" TEXT,
    ADD COLUMN "approvedRevisionId" TEXT,
    ADD COLUMN "scheduledRevisionId" TEXT;

-- Snapshot the current effective article content once. The legacy ArticleVersion
-- rows remain intact and are not misrepresented as full immutable revisions.
INSERT INTO "ArticleRevision" (
    "id", "articleId", "revisionNumber", "slug", "title", "dek", "category",
    "tags", "body", "heroImage", "heroAlt", "imageCredit", "galleryImages",
    "readMinutes", "featured", "seoMetadata", "contentFormatVersion", "contentHash",
    "authorId", "createdByUserId", "createdByLabel", "createdAt"
)
SELECT
    'rev_legacy_' || a."id",
    a."id",
    1,
    a."slug",
    a."title",
    a."dek",
    a."category",
    a."tags",
    a."body",
    a."heroImage",
    a."heroAlt",
    a."imageCredit",
    a."galleryImages",
    a."readMinutes",
    a."featured",
    '{}'::jsonb,
    1,
    NULL,
    a."authorId",
    NULL,
    'legacy-baseline-snapshot',
    CURRENT_TIMESTAMP
FROM "Article" a;

UPDATE "Article" a
SET
    "currentRevisionId" = r."id",
    "publishedRevisionId" = CASE WHEN a."status" = 'PUBLISHED' THEN r."id" ELSE NULL END,
    "approvedRevisionId" = CASE WHEN a."status" = 'PUBLISHED' THEN r."id" ELSE NULL END
FROM "ArticleRevision" r
WHERE r."articleId" = a."id"
  AND r."revisionNumber" = 1;

ALTER TABLE "Article"
    ALTER COLUMN "currentRevisionId" SET NOT NULL;

CREATE UNIQUE INDEX "Article_id_publicationId_key" ON "Article"("id", "publicationId");
ALTER TABLE "Article"
    ADD CONSTRAINT "Article_currentRevision_fkey"
        FOREIGN KEY ("id", "currentRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    ADD CONSTRAINT "Article_publishedRevision_fkey"
        FOREIGN KEY ("id", "publishedRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    ADD CONSTRAINT "Article_approvedRevision_fkey"
        FOREIGN KEY ("id", "approvedRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    ADD CONSTRAINT "Article_scheduledRevision_fkey"
        FOREIGN KEY ("id", "scheduledRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    ADD CONSTRAINT "Article_published_requires_exact_approval_check"
        CHECK (
            "status" <> 'PUBLISHED'
            OR (
                "publishedRevisionId" IS NOT NULL
                AND "approvedRevisionId" = "publishedRevisionId"
            )
        ),
    ADD CONSTRAINT "Article_aggregateVersion_check" CHECK ("aggregateVersion" > 0);


CREATE TABLE "ArticleRevisionApproval" (
    "id" TEXT NOT NULL,
    "articleId" TEXT NOT NULL,
    "revisionId" TEXT NOT NULL,
    "decision" "RevisionDecision" NOT NULL,
    "source" "ApprovalSource" NOT NULL,
    "reviewerUserId" TEXT,
    "note" TEXT NOT NULL,
    "policyVersion" VARCHAR(64) NOT NULL,
    "decidedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "ArticleRevisionApproval_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "ArticleRevisionApproval_revision_fkey"
        FOREIGN KEY ("articleId", "revisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ArticleRevisionApproval_reviewer_fkey"
        FOREIGN KEY ("reviewerUserId") REFERENCES "User"("id")
        ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT "ArticleRevisionApproval_source_check"
        CHECK (
            ("source" = 'HUMAN' AND "reviewerUserId" IS NOT NULL)
            OR ("source" = 'LEGACY_PUBLISHED_STATE' AND "reviewerUserId" IS NULL)
        )
);
CREATE INDEX "ArticleRevisionApproval_article_decidedAt_idx"
    ON "ArticleRevisionApproval"("articleId", "decidedAt" DESC);

-- Explicit migration provenance: this is not a fabricated historical reviewer event.
INSERT INTO "ArticleRevisionApproval" (
    "id", "articleId", "revisionId", "decision", "source",
    "reviewerUserId", "note", "policyVersion", "decidedAt"
)
SELECT
    'approval_legacy_' || a."id",
    a."id",
    r."id",
    'APPROVED',
    'LEGACY_PUBLISHED_STATE',
    NULL,
    'Baseline inferred from the legacy PUBLISHED state. The legacy schema did not retain the original reviewer identity or approval event.',
    'legacy-published-state-v1',
    CURRENT_TIMESTAMP
FROM "Article" a
JOIN "ArticleRevision" r
  ON r."articleId" = a."id" AND r."revisionNumber" = 1
WHERE a."status" = 'PUBLISHED';

-- Revision content and approval decisions are append-only. New edits create a new row.
CREATE FUNCTION "reject_article_revision_mutation"() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Article revisions are immutable; create a new revision instead.'
        USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER "ArticleRevision_immutable_trigger"
    BEFORE UPDATE OR DELETE ON "ArticleRevision"
    FOR EACH ROW EXECUTE FUNCTION "reject_article_revision_mutation"();

CREATE FUNCTION "reject_legacy_article_version_mutation"() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Legacy article-version snapshots are immutable.'
        USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER "ArticleVersion_append_only_trigger"
    BEFORE UPDATE OR DELETE ON "ArticleVersion"
    FOR EACH ROW EXECUTE FUNCTION "reject_legacy_article_version_mutation"();

CREATE FUNCTION "reject_revision_approval_mutation"() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Revision approval decisions are append-only.'
        USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER "ArticleRevisionApproval_append_only_trigger"
    BEFORE UPDATE OR DELETE ON "ArticleRevisionApproval"
    FOR EACH ROW EXECUTE FUNCTION "reject_revision_approval_mutation"();

-- Existing media is retained as shared legacy media. New uploads must set both
-- tenant columns; this avoids assigning a shared asset to an arbitrary publication.
ALTER TABLE "MediaAsset"
    ADD COLUMN "organizationId" TEXT,
    ADD COLUMN "publicationId" TEXT,
    ADD CONSTRAINT "MediaAsset_tenant_pair_check"
        CHECK (
            ("organizationId" IS NULL AND "publicationId" IS NULL)
            OR ("organizationId" IS NOT NULL AND "publicationId" IS NOT NULL)
        ),
    ADD CONSTRAINT "MediaAsset_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE;
CREATE INDEX "MediaAsset_publication_createdAt_idx"
    ON "MediaAsset"("publicationId", "createdAt" DESC);


CREATE TABLE "ScheduledPublicationJob" (
    "id" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "publicationId" TEXT NOT NULL,
    "articleId" TEXT NOT NULL,
    "revisionId" TEXT NOT NULL,
    "scheduledAt" TIMESTAMPTZ NOT NULL,
    "publicationTimeZone" VARCHAR(64) NOT NULL,
    "status" "ScheduledJobStatus" NOT NULL DEFAULT 'READY',
    "idempotencyKey" VARCHAR(160) NOT NULL,
    "attemptCount" INTEGER NOT NULL DEFAULT 0,
    "maxAttempts" INTEGER NOT NULL DEFAULT 8,
    "nextAttemptAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "leaseOwner" VARCHAR(160),
    "leaseExpiresAt" TIMESTAMPTZ,
    "publishedAt" TIMESTAMPTZ,
    "lastError" TEXT,
    "createdByUserId" TEXT,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updatedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "ScheduledPublicationJob_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "ScheduledPublicationJob_idempotencyKey_key" UNIQUE ("idempotencyKey"),
    CONSTRAINT "ScheduledPublicationJob_article_revision_key" UNIQUE ("articleId", "revisionId"),
    CONSTRAINT "ScheduledPublicationJob_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ScheduledPublicationJob_article_fkey"
        FOREIGN KEY ("articleId", "publicationId")
        REFERENCES "Article"("id", "publicationId")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ScheduledPublicationJob_revision_fkey"
        FOREIGN KEY ("articleId", "revisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ScheduledPublicationJob_createdBy_fkey"
        FOREIGN KEY ("createdByUserId") REFERENCES "User"("id")
        ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT "ScheduledPublicationJob_attempts_check"
        CHECK ("attemptCount" >= 0 AND "maxAttempts" > 0),
    CONSTRAINT "ScheduledPublicationJob_lease_check"
        CHECK (
            ("status" = 'LEASED' AND "leaseOwner" IS NOT NULL AND "leaseExpiresAt" IS NOT NULL)
            OR
            ("status" <> 'LEASED' AND "leaseOwner" IS NULL AND "leaseExpiresAt" IS NULL)
        ),
    CONSTRAINT "ScheduledPublicationJob_success_check"
        CHECK ("status" <> 'PUBLISHED' OR "publishedAt" IS NOT NULL)
);
CREATE INDEX "ScheduledPublicationJob_ready_idx"
    ON "ScheduledPublicationJob"("scheduledAt", "nextAttemptAt")
    WHERE "status" IN ('READY', 'RETRY');
CREATE INDEX "ScheduledPublicationJob_expired_lease_idx"
    ON "ScheduledPublicationJob"("leaseExpiresAt")
    WHERE "status" = 'LEASED';


CREATE TABLE "TransactionalOutbox" (
    "id" TEXT NOT NULL,
    "eventKey" VARCHAR(200) NOT NULL,
    "aggregateType" VARCHAR(80) NOT NULL,
    "aggregateId" TEXT NOT NULL,
    "aggregateVersion" BIGINT NOT NULL,
    "eventType" VARCHAR(120) NOT NULL,
    "schemaVersion" INTEGER NOT NULL DEFAULT 1,
    "payload" JSONB NOT NULL,
    "status" "OutboxStatus" NOT NULL DEFAULT 'PENDING',
    "attemptCount" INTEGER NOT NULL DEFAULT 0,
    "availableAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "leaseOwner" VARCHAR(160),
    "leaseExpiresAt" TIMESTAMPTZ,
    "deliveredAt" TIMESTAMPTZ,
    "deadLetteredAt" TIMESTAMPTZ,
    "lastError" TEXT,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updatedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "TransactionalOutbox_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "TransactionalOutbox_eventKey_key" UNIQUE ("eventKey"),
    CONSTRAINT "TransactionalOutbox_aggregate_event_version_key"
        UNIQUE ("aggregateType", "aggregateId", "aggregateVersion", "eventType"),
    CONSTRAINT "TransactionalOutbox_version_check"
        CHECK ("aggregateVersion" > 0 AND "schemaVersion" > 0 AND "attemptCount" >= 0),
    CONSTRAINT "TransactionalOutbox_lease_check"
        CHECK (
            ("status" = 'LEASED' AND "leaseOwner" IS NOT NULL AND "leaseExpiresAt" IS NOT NULL)
            OR
            ("status" <> 'LEASED' AND "leaseOwner" IS NULL AND "leaseExpiresAt" IS NULL)
        ),
    CONSTRAINT "TransactionalOutbox_delivery_check"
        CHECK (
            ("status" = 'DELIVERED' AND "deliveredAt" IS NOT NULL)
            OR ("status" <> 'DELIVERED' AND "deliveredAt" IS NULL)
        )
);
CREATE INDEX "TransactionalOutbox_pending_idx"
    ON "TransactionalOutbox"("availableAt", "createdAt")
    WHERE "status" = 'PENDING';
CREATE INDEX "TransactionalOutbox_expired_lease_idx"
    ON "TransactionalOutbox"("leaseExpiresAt")
    WHERE "status" = 'LEASED';
CREATE INDEX "TransactionalOutbox_dead_letter_idx"
    ON "TransactionalOutbox"("deadLetteredAt")
    WHERE "status" = 'DEAD_LETTER';

CREATE TABLE "OutboxConsumerReceipt" (
    "consumerName" VARCHAR(120) NOT NULL,
    "eventId" TEXT NOT NULL,
    "processedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "OutboxConsumerReceipt_pkey" PRIMARY KEY ("consumerName", "eventId"),
    CONSTRAINT "OutboxConsumerReceipt_event_fkey"
        FOREIGN KEY ("eventId") REFERENCES "TransactionalOutbox"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE
);

CREATE TABLE "EditorialAuditEvent" (
    "id" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "publicationId" TEXT NOT NULL,
    "articleId" TEXT,
    "revisionId" TEXT,
    "actorUserId" TEXT,
    "actorLabel" TEXT NOT NULL,
    "eventType" VARCHAR(120) NOT NULL,
    "schemaVersion" INTEGER NOT NULL DEFAULT 1,
    "payload" JSONB NOT NULL DEFAULT '{}',
    "occurredAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "EditorialAuditEvent_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "EditorialAuditEvent_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "EditorialAuditEvent_article_fkey"
        FOREIGN KEY ("articleId", "publicationId")
        REFERENCES "Article"("id", "publicationId")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "EditorialAuditEvent_revision_fkey"
        FOREIGN KEY ("articleId", "revisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "EditorialAuditEvent_actor_fkey"
        FOREIGN KEY ("actorUserId") REFERENCES "User"("id")
        ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT "EditorialAuditEvent_version_check" CHECK ("schemaVersion" > 0)
);
CREATE INDEX "EditorialAuditEvent_publication_time_idx"
    ON "EditorialAuditEvent"("publicationId", "occurredAt" DESC);
CREATE INDEX "EditorialAuditEvent_article_time_idx"
    ON "EditorialAuditEvent"("articleId", "occurredAt" DESC);

CREATE FUNCTION "reject_audit_event_mutation"() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Editorial audit events are append-only.'
        USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER "EditorialAuditEvent_append_only_trigger"
    BEFORE UPDATE OR DELETE ON "EditorialAuditEvent"
    FOR EACH ROW EXECUTE FUNCTION "reject_audit_event_mutation"();

CREATE TABLE "CommandIdempotency" (
    "id" TEXT NOT NULL,
    "actorUserId" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "publicationId" TEXT NOT NULL,
    "operation" VARCHAR(120) NOT NULL,
    "idempotencyKey" VARCHAR(160) NOT NULL,
    "requestHash" CHAR(64) NOT NULL,
    "responseStatus" INTEGER,
    "responsePayload" JSONB,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "expiresAt" TIMESTAMPTZ NOT NULL,
    CONSTRAINT "CommandIdempotency_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "CommandIdempotency_actor_scope_key"
        UNIQUE ("actorUserId", "organizationId", "publicationId", "operation", "idempotencyKey"),
    CONSTRAINT "CommandIdempotency_actor_fkey"
        FOREIGN KEY ("actorUserId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "CommandIdempotency_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "CommandIdempotency_hash_check"
        CHECK ("requestHash" ~ '^[0-9a-f]{64}$'),
    CONSTRAINT "CommandIdempotency_expiry_check" CHECK ("expiresAt" > "createdAt")
);
CREATE INDEX "CommandIdempotency_expiry_idx" ON "CommandIdempotency"("expiresAt");

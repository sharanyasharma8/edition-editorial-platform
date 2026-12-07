-- Keep the existing Article.status and mutable content columns as the legacy
-- reader projection until Next.js public queries have switched to immutable revision
-- pointers. workflowStatus is the Java editorial state. Saving a new draft must not
-- make a currently published article disappear from legacy readers or replace its
-- public fields with private draft content.

ALTER TABLE "Article"
    ADD COLUMN "workflowStatus" "ArticleStatus";

UPDATE "Article"
SET "workflowStatus" = "status";

ALTER TABLE "Article"
    ALTER COLUMN "workflowStatus" SET DEFAULT 'DRAFT',
    ALTER COLUMN "workflowStatus" SET NOT NULL;

CREATE INDEX "Article_workflowStatus_publication_idx"
    ON "Article"("publicationId", "workflowStatus", "updatedAt" DESC);

COMMENT ON COLUMN "Article"."status" IS
    'Legacy reader visibility projection retained during Next.js/Prisma transition. Java command paths must not use this as the working editorial state.';
COMMENT ON COLUMN "Article"."workflowStatus" IS
    'Authoritative editorial lifecycle state for the Java domain. Public delivery is determined by publishedRevisionId.';

-- Preserve the author/byline details that were visible when a revision was created.
-- Legacy revision rows are backfilled from the current Author profile because the
-- old schema did not retain historical byline snapshots. This is migration-time
-- reconstruction, not a claim that the original historical display values are known.
ALTER TABLE "ArticleRevision"
    ADD COLUMN "authorName" TEXT,
    ADD COLUMN "authorSlug" TEXT,
    ADD COLUMN "authorRole" TEXT,
    ADD COLUMN "authorBio" TEXT,
    ADD COLUMN "authorAvatar" TEXT;

UPDATE "ArticleRevision" r
SET
    "authorName" = a."name",
    "authorSlug" = a."slug",
    "authorRole" = a."role",
    "authorBio" = a."bio",
    "authorAvatar" = a."avatar"
FROM "Author" a
WHERE a."id" = r."authorId";

ALTER TABLE "ArticleRevision"
    ALTER COLUMN "authorName" SET NOT NULL,
    ALTER COLUMN "authorSlug" SET NOT NULL,
    ALTER COLUMN "authorRole" SET NOT NULL,
    ALTER COLUMN "authorBio" SET NOT NULL,
    ALTER COLUMN "authorAvatar" SET NOT NULL;

ALTER TABLE "ArticleRevision"
    ADD CONSTRAINT "ArticleRevision_author_snapshot_check"
    CHECK (
        length(trim("authorName")) > 0
        AND length(trim("authorSlug")) > 0
        AND length(trim("authorRole")) > 0
    );

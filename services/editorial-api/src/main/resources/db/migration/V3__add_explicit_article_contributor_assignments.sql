-- Ownership of legacy Author profiles was not tied reliably to a login user.
-- Do not infer this relationship from email, slug or display name. Explicit assignments
-- must be created by a publication editor/admin after identity verification.
CREATE TYPE "ArticleAssignmentRole" AS ENUM ('PRIMARY_AUTHOR', 'CONTRIBUTOR');

CREATE TABLE "ArticleContributorAssignment" (
    "id" TEXT NOT NULL,
    "organizationId" TEXT NOT NULL,
    "publicationId" TEXT NOT NULL,
    "articleId" TEXT NOT NULL,
    "userId" TEXT NOT NULL,
    "role" "ArticleAssignmentRole" NOT NULL,
    "assignedByUserId" TEXT NOT NULL,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "ArticleContributorAssignment_pkey" PRIMARY KEY ("id"),
    CONSTRAINT "ArticleContributorAssignment_article_user_key"
        UNIQUE ("articleId", "userId"),
    CONSTRAINT "ArticleContributorAssignment_publication_fkey"
        FOREIGN KEY ("organizationId", "publicationId")
        REFERENCES "Publication"("organizationId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ArticleContributorAssignment_article_fkey"
        FOREIGN KEY ("articleId", "publicationId")
        REFERENCES "Article"("id", "publicationId")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ArticleContributorAssignment_user_fkey"
        FOREIGN KEY ("userId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "ArticleContributorAssignment_assignedBy_fkey"
        FOREIGN KEY ("assignedByUserId") REFERENCES "User"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE
);

CREATE UNIQUE INDEX "ArticleContributorAssignment_primary_author_key"
    ON "ArticleContributorAssignment"("articleId")
    WHERE "role" = 'PRIMARY_AUTHOR';

CREATE INDEX "ArticleContributorAssignment_user_publication_idx"
    ON "ArticleContributorAssignment"("userId", "publicationId");


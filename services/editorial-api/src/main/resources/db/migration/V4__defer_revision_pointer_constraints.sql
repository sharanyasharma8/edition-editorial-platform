-- Allow an article and its first immutable revision to be inserted in one transaction.
-- Article.currentRevisionId references ArticleRevision.articleId/id and ArticleRevision
-- references Article.id, so the relationship is intentionally deferred until commit.
ALTER TABLE "Article"
    DROP CONSTRAINT "Article_currentRevision_fkey",
    DROP CONSTRAINT "Article_publishedRevision_fkey",
    DROP CONSTRAINT "Article_approvedRevision_fkey",
    DROP CONSTRAINT "Article_scheduledRevision_fkey";

ALTER TABLE "Article"
    ADD CONSTRAINT "Article_currentRevision_fkey"
        FOREIGN KEY ("id", "currentRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE
        DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT "Article_publishedRevision_fkey"
        FOREIGN KEY ("id", "publishedRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE
        DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT "Article_approvedRevision_fkey"
        FOREIGN KEY ("id", "approvedRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE
        DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT "Article_scheduledRevision_fkey"
        FOREIGN KEY ("id", "scheduledRevisionId")
        REFERENCES "ArticleRevision"("articleId", "id")
        ON DELETE RESTRICT ON UPDATE CASCADE
        DEFERRABLE INITIALLY DEFERRED;

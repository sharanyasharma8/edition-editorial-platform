-- An explicit article assignment is only meaningful while the user belongs to
-- the same publication. Runtime authorization still checks ACTIVE status on every
-- command; this FK prevents an assignment from pointing to a nonexistent membership.
ALTER TABLE "ArticleContributorAssignment"
    ADD CONSTRAINT "ArticleContributorAssignment_membership_fkey"
    FOREIGN KEY ("userId", "publicationId")
    REFERENCES "PublicationMembership"("userId", "publicationId")
    ON DELETE RESTRICT ON UPDATE CASCADE;

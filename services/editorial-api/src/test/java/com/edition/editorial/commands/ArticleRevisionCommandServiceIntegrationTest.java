package com.edition.editorial.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.edition.editorial.workflow.ArticleStatus;
import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
@Transactional
class ArticleRevisionCommandServiceIntegrationTest {

    @Autowired
    private ArticleRevisionCommandService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void savesCompleteRevisionAndKeepsPreviouslyPublishedReaderContentUnchanged() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        SaveArticleRevisionCommand command = command(fixture, 1, "save-live-1", "A revised headline");

        RevisionSaveResult result = service.saveDraftRevision(
                new VerifiedEditorialActor(fixture.userId()), command);

        assertThat(result.revisionNumber()).isEqualTo(2);
        assertThat(result.aggregateVersion()).isEqualTo(2);
        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(result.publishedRevisionId()).isEqualTo(fixture.initialRevisionId());
        assertThat(result.contentHash()).matches("[0-9a-f]{64}");

        Map<String, Object> article = jdbc.queryForMap("""
                SELECT "status"::text AS "status",
                       "workflowStatus"::text AS "workflowStatus",
                       "title", "body", "heroAlt", "imageCredit",
                       "currentRevisionId", "publishedRevisionId", "aggregateVersion"
                FROM "Article"
                WHERE "id" = ?
                """, fixture.articleId());

        assertThat(article.get("status")).isEqualTo("PUBLISHED");
        assertThat(article.get("workflowStatus")).isEqualTo("DRAFT");
        assertThat(article.get("title")).isEqualTo("Original live headline");
        assertThat(article.get("body")).isEqualTo("Original live copy.");
        assertThat(article.get("heroAlt")).isEqualTo("Original live image alt text");
        assertThat(article.get("imageCredit")).isEqualTo("Original live photographer");
        assertThat(article.get("currentRevisionId")).isEqualTo(result.revisionId());
        assertThat(article.get("publishedRevisionId")).isEqualTo(fixture.initialRevisionId());
        assertThat(((Number) article.get("aggregateVersion")).longValue()).isEqualTo(2);

        Map<String, Object> revision = jdbc.queryForMap("""
                SELECT "title", "body", "heroAlt", "imageCredit",
                       "galleryImages"::text AS "gallery",
                       "seoMetadata"::text AS "seo",
                       "contentHash", "authorId", "authorName", "authorSlug", "authorRole",
                       "authorBio", "authorAvatar", "createdByUserId"
                FROM "ArticleRevision"
                WHERE "id" = ?
                """, result.revisionId());

        assertThat(revision.get("title")).isEqualTo("A revised headline");
        assertThat(revision.get("body").toString()).contains("## Materials", "> A considered quote");
        assertThat(revision.get("heroAlt")).isEqualTo("A carefully composed editorial image");
        assertThat(revision.get("imageCredit")).isEqualTo("Photographer / EDITION");
        assertThat(revision.get("gallery").toString()).contains("Gallery detail");
        assertThat(revision.get("seo").toString()).contains("Revised story");
        assertThat(revision.get("contentHash").toString().trim()).isEqualTo(result.contentHash());
        assertThat(revision.get("authorId")).isEqualTo(fixture.authorId());
        assertThat(revision.get("authorName")).isEqualTo("Integration Author");
        assertThat(revision.get("authorSlug")).isEqualTo("author-" + fixture.authorId().substring(4));
        assertThat(revision.get("authorRole")).isEqualTo("Contributor");
        assertThat(revision.get("authorBio")).isEqualTo("Bio");
        assertThat(revision.get("authorAvatar")).isEqualTo("");
        assertThat(revision.get("createdByUserId")).isEqualTo(fixture.userId());

        assertThat(countForArticle("ArticleRevision", fixture.articleId())).isEqualTo(2);
        assertThat(countForArticle("EditorialAuditEvent", fixture.articleId())).isEqualTo(1);
        assertThat(countForAggregate("TransactionalOutbox", fixture.articleId())).isEqualTo(1);
        assertThat(countForActor("CommandIdempotency", fixture.userId())).isEqualTo(1);
    }

    @Test
    void returnsOriginalResultForIdempotentRetryWithoutDuplicatingSideEffects() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        SaveArticleRevisionCommand command = command(fixture, 1, "same-key", "Same headline");
        VerifiedEditorialActor actor = new VerifiedEditorialActor(fixture.userId());

        RevisionSaveResult first = service.saveDraftRevision(actor, command);
        RevisionSaveResult replay = service.saveDraftRevision(actor, command);

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.revisionId()).isEqualTo(first.revisionId());
        assertThat(replay.aggregateVersion()).isEqualTo(first.aggregateVersion());
        assertThat(countForArticle("ArticleRevision", fixture.articleId())).isEqualTo(2);
        assertThat(countForArticle("EditorialAuditEvent", fixture.articleId())).isEqualTo(1);
        assertThat(countForAggregate("TransactionalOutbox", fixture.articleId())).isEqualTo(1);
    }

    @Test
    void rejectsReusingAnIdempotencyKeyForDifferentContent() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        VerifiedEditorialActor actor = new VerifiedEditorialActor(fixture.userId());
        service.saveDraftRevision(actor, command(fixture, 1, "same-key", "First headline"));

        assertViolation(
                () -> service.saveDraftRevision(
                        actor, command(fixture, 1, "same-key", "Different headline")),
                WorkflowErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void rechecksCurrentAuthorizationBeforeReturningAnIdempotentReplay() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        VerifiedEditorialActor actor = new VerifiedEditorialActor(fixture.userId());
        SaveArticleRevisionCommand command = command(fixture, 1, "revoked-replay", "Headline");
        service.saveDraftRevision(actor, command);

        jdbc.update("""
                UPDATE "PublicationMembership"
                SET "status" = 'SUSPENDED'
                WHERE "userId" = ? AND "publicationId" = ?
                """, fixture.userId(), fixture.publicationId());

        assertViolation(
                () -> service.saveDraftRevision(actor, command),
                WorkflowErrorCode.MEMBERSHIP_REQUIRED);
    }

    @Test
    void rejectsStaleAggregateVersionWithoutCreatingRevisionOrEvents() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);

        assertViolation(
                () -> service.saveDraftRevision(
                        new VerifiedEditorialActor(fixture.userId()),
                        command(fixture, 2, "stale-version", "Stale headline")),
                WorkflowErrorCode.CONCURRENT_MODIFICATION);

        assertThat(countForArticle("ArticleRevision", fixture.articleId())).isEqualTo(1);
        assertThat(countForArticle("EditorialAuditEvent", fixture.articleId())).isZero();
        assertThat(countForAggregate("TransactionalOutbox", fixture.articleId())).isZero();
    }

    @Test
    void authorCanEditOnlyAnExplicitlyAssignedUnpublishedStory() {
        Fixture fixture = fixture("AUTHOR", "DRAFT", true);
        SaveArticleRevisionCommand command = command(fixture, 1, "author-save", "Author draft");

        RevisionSaveResult result = service.saveDraftRevision(
                new VerifiedEditorialActor(fixture.userId()), command);

        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(countForArticle("ArticleRevision", fixture.articleId())).isEqualTo(2);
    }

    @Test
    void authorWithoutAnExplicitArticleAssignmentCannotEdit() {
        Fixture fixture = fixture("AUTHOR", "DRAFT", false);

        assertViolation(
                () -> service.saveDraftRevision(
                        new VerifiedEditorialActor(fixture.userId()),
                        command(fixture, 1, "unassigned-author", "Unauthorized draft")),
                WorkflowErrorCode.OWNERSHIP_REQUIRED);

        assertThat(countForArticle("ArticleRevision", fixture.articleId())).isEqualTo(1);
    }

    @Test
    void crossPublicationArticleIdCannotBeUsedAsAValidTarget() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        String otherPublication = "pub_" + token();

        jdbc.update("""
                INSERT INTO "Publication" ("id", "slug", "name", "organizationId", "timeZone",
                                           "timeZoneConfirmedAt")
                VALUES (?, ?, 'Other publication', 'org_legacy_edition', 'UTC', CURRENT_TIMESTAMP)
                """, otherPublication, "other-" + token());

        jdbc.update("""
                INSERT INTO "PublicationMembership" (
                    "id", "organizationId", "publicationId", "userId", "role", "status"
                )
                VALUES (?, 'org_legacy_edition', ?, ?, 'EDITOR', 'ACTIVE')
                """, "mem_" + token(), otherPublication, fixture.userId());

        SaveArticleRevisionCommand crossTenant = new SaveArticleRevisionCommand(
                "org_legacy_edition",
                otherPublication,
                fixture.articleId(),
                1,
                "cross-publication",
                content("Cross publication attempt"));

        assertViolation(
                () -> service.saveDraftRevision(new VerifiedEditorialActor(fixture.userId()), crossTenant),
                WorkflowErrorCode.ARTICLE_NOT_FOUND);
    }

    @Test
    void editingAScheduledStoryCancelsItsDurableJobInTheSameTransaction() {
        Fixture fixture = fixture("EDITOR", "SCHEDULED", false);
        jdbc.update("""
                INSERT INTO "ScheduledPublicationJob" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "scheduledAt", "publicationTimeZone", "status", "idempotencyKey"
                )
                VALUES (?, 'org_legacy_edition', ?, ?, ?, ?, 'Europe/London', 'READY', ?)
                """,
                "job_" + token(),
                fixture.publicationId(),
                fixture.articleId(),
                fixture.initialRevisionId(),
                Timestamp.from(Instant.parse("2026-12-31T12:30:00Z")),
                "schedule-" + token());

        RevisionSaveResult result = service.saveDraftRevision(
                new VerifiedEditorialActor(fixture.userId()),
                command(fixture, 1, "edit-scheduled", "Rescheduled story edit"));

        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "ScheduledPublicationJob" WHERE "articleId" = ?
                """, String.class, fixture.articleId())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("""
                SELECT "workflowStatus"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("DRAFT");
    }

    @Test
    void rejectsSlugAlreadyUsedByAnotherArticlesCurrentImmutableRevision() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        insertAnotherArticleWithCurrentSlug(fixture, "revised-story");

        assertViolation(
                () -> service.saveDraftRevision(
                        new VerifiedEditorialActor(fixture.userId()),
                        command(fixture, 1, "duplicate-revision-slug", "Duplicate slug")),
                WorkflowErrorCode.INVALID_CONTENT);

        assertThat(countForArticle("ArticleRevision", fixture.articleId())).isEqualTo(1);
    }

    private Fixture fixture(String role, String status, boolean assignAuthor) {
        String suffix = token();
        String userId = "usr_" + suffix;
        String publicationId = "pub_" + suffix;
        String authorId = "aut_" + suffix;
        String articleId = "art_" + suffix;
        String initialRevisionId = "rev_initial_" + suffix;

        jdbc.update("""
                INSERT INTO "User" ("id", "email", "name", "role", "passwordHash")
                VALUES (?, ?, 'Integration Editor', ?::"UserRole", 'scrypt$fixture')
                """, userId, suffix + "@integration.example", role);

        jdbc.update("""
                INSERT INTO "OrganizationMembership" (
                    "id", "organizationId", "userId", "role", "status"
                )
                VALUES (?, 'org_legacy_edition', ?, 'MEMBER', 'ACTIVE')
                """, "orgmem_" + suffix, userId);

        jdbc.update("""
                INSERT INTO "Publication" ("id", "slug", "name", "organizationId", "timeZone",
                                           "timeZoneConfirmedAt")
                VALUES (?, ?, 'Integration publication', 'org_legacy_edition', 'Europe/London',
                        CURRENT_TIMESTAMP)
                """, publicationId, "integration-" + suffix);

        jdbc.update("""
                INSERT INTO "PublicationMembership" (
                    "id", "organizationId", "publicationId", "userId", "role", "status"
                )
                VALUES (?, 'org_legacy_edition', ?, ?, ?::"PublicationRole", 'ACTIVE')
                """, "mem_" + suffix, publicationId, userId, role);

        jdbc.update("""
                INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                VALUES (?, ?, 'Integration Author', 'Contributor', 'Bio', '')
                """, authorId, "author-" + suffix);

        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "scheduledAt", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "scheduledRevisionId",
                    "workflowStatus"
                )
                VALUES (
                    ?, ?, 'Original live headline', 'Original deck', 'Culture', ARRAY['Culture'],
                    '[]'::jsonb, 'https://images.example.test/original.jpg',
                    'Original live image alt text', 'Original live photographer', 4, false,
                    ?::"ArticleStatus", 'Original live copy.',
                    CASE WHEN ? = 'SCHEDULED' THEN TIMESTAMP '2026-12-31 12:30:00' ELSE NULL END,
                    CASE WHEN ? = 'PUBLISHED' THEN TIMESTAMP '2026-12-01 09:00:00' ELSE NULL END,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, ?, 1, ?, ?, ?, ?, ?::"ArticleStatus"
                )
                """,
                articleId,
                "story-" + suffix,
                status,
                status,
                status,
                publicationId,
                authorId,
                initialRevisionId,
                "PUBLISHED".equals(status) ? initialRevisionId : null,
                "PUBLISHED".equals(status) ? initialRevisionId : null,
                "SCHEDULED".equals(status) ? initialRevisionId : null,
                status);

        jdbc.update("""
                INSERT INTO "ArticleRevision" (
                    "id", "articleId", "revisionNumber", "slug", "title", "dek", "category",
                    "tags", "body", "heroImage", "heroAlt", "imageCredit", "galleryImages",
                    "readMinutes", "featured", "seoMetadata", "contentFormatVersion",
                    "contentHash", "authorId", "authorName", "authorSlug", "authorRole",
                    "authorBio", "authorAvatar", "createdByUserId", "createdByLabel", "createdAt"
                )
                VALUES (
                    ?, ?, 1, ?, 'Original live headline', 'Original deck', 'Culture',
                    ARRAY['Culture'], 'Original live copy.', 'https://images.example.test/original.jpg',
                    'Original live image alt text', 'Original live photographer', '[]'::jsonb,
                    4, false, '{}'::jsonb, 1, ?, ?, 'Integration Author', ?, 'Contributor',
                    'Bio', '', ?, 'Integration fixture', CURRENT_TIMESTAMP
                )
                """,
                initialRevisionId,
                articleId,
                "story-" + suffix,
                "a".repeat(64),
                authorId,
                "author-" + suffix,
                userId);

        if ("AUTHOR".equals(role) && assignAuthor) {
            jdbc.update("""
                    INSERT INTO "ArticleContributorAssignment" (
                        "id", "organizationId", "publicationId", "articleId",
                        "userId", "role", "assignedByUserId"
                    )
                    VALUES (?, 'org_legacy_edition', ?, ?, ?, 'PRIMARY_AUTHOR', ?)
                    """,
                    "assignment_" + suffix,
                    publicationId,
                    articleId,
                    userId,
                    userId);
        }

        return new Fixture(userId, publicationId, authorId, articleId, initialRevisionId);
    }

    private void insertAnotherArticleWithCurrentSlug(Fixture fixture, String revisionSlug) {
        String suffix = token();
        String articleId = "art_" + suffix;
        String revisionId = "rev_" + suffix;

        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "workflowStatus"
                )
                VALUES (
                    ?, ?, 'Another live headline', 'Another deck', 'Culture', ARRAY['Culture'],
                    '[]'::jsonb, 'https://images.example.test/other.jpg',
                    'Another descriptive image alt', 'Another photographer', 3, false,
                    'PUBLISHED', 'Another published body.', CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, ?, 1, ?, ?, ?, 'PUBLISHED'
                )
                """,
                articleId,
                "other-" + suffix,
                fixture.publicationId(),
                fixture.authorId(),
                revisionId,
                revisionId,
                revisionId);

        jdbc.update("""
                INSERT INTO "ArticleRevision" (
                    "id", "articleId", "revisionNumber", "slug", "title", "dek", "category",
                    "tags", "body", "heroImage", "heroAlt", "imageCredit", "galleryImages",
                    "readMinutes", "featured", "seoMetadata", "contentFormatVersion",
                    "contentHash", "authorId", "authorName", "authorSlug", "authorRole",
                    "authorBio", "authorAvatar", "createdByUserId", "createdByLabel"
                )
                VALUES (
                    ?, ?, 1, ?, 'Another live headline', 'Another deck', 'Culture',
                    ARRAY['Culture'], 'Another published body.',
                    'https://images.example.test/other.jpg',
                    'Another descriptive image alt', 'Another photographer', '[]'::jsonb,
                    3, false, '{}'::jsonb, 1, ?, ?, 'Integration Author', ?, 'Contributor',
                    'Bio', '', ?, 'Integration fixture'
                )
                """,
                revisionId,
                articleId,
                revisionSlug,
                "b".repeat(64),
                fixture.authorId(),
                jdbc.queryForObject("SELECT \"slug\" FROM \"Author\" WHERE \"id\" = ?", String.class, fixture.authorId()),
                fixture.userId());
    }

    private SaveArticleRevisionCommand command(
            Fixture fixture,
            long expectedVersion,
            String idempotencyKey,
            String title) {
        return new SaveArticleRevisionCommand(
                "org_legacy_edition",
                fixture.publicationId(),
                fixture.articleId(),
                expectedVersion,
                idempotencyKey,
                content(title));
    }

    private ArticleRevisionContent content(String title) {
        return new ArticleRevisionContent(
                "revised-story",
                title,
                "A revised editorial deck",
                "Culture",
                List.of("Culture", "Design"),
                "A revised opening paragraph.\n\n## Materials\n\nA material-focused paragraph.\n\n> A considered quote — Editorial desk",
                "https://images.example.test/revised.jpg",
                "A carefully composed editorial image",
                "Photographer / EDITION",
                List.of(new ArticleRevisionContent.GalleryImage(
                        "https://images.example.test/gallery.jpg",
                        "Gallery detail showing a textured surface",
                        "Gallery photographer / EDITION")),
                Map.of("description", "Revised story", "socialTitle", title),
                6,
                true);
    }

    private long countForArticle(String table, String articleId) {
        String column = table.equals("ArticleRevision") ? "articleId" : "articleId";
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE \"" + column + "\" = ?",
                Long.class,
                articleId);
    }

    private long countForAggregate(String table, String articleId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE \"aggregateId\" = ?",
                Long.class,
                articleId);
    }

    private long countForActor(String table, String userId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE \"actorUserId\" = ?",
                Long.class,
                userId);
    }

    private void assertViolation(ThrowableAssert.ThrowingCallable operation, WorkflowErrorCode code) {
        assertThatThrownBy(operation)
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode()).isEqualTo(code));
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Fixture(
            String userId,
            String publicationId,
            String authorId,
            String articleId,
            String initialRevisionId) {
    }
}

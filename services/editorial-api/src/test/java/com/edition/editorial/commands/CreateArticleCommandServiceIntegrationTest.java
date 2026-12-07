package com.edition.editorial.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;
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
class CreateArticleCommandServiceIntegrationTest {

    @Autowired
    private CreateArticleCommandService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void authorCreatesAnAssignedUnpublishedArticleAndFirstImmutableRevision() {
        Fixture fixture = fixture("AUTHOR");
        CreateArticleResult result = create(fixture, "create-author-1", "A complete first draft");

        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(result.revisionNumber()).isEqualTo(1);
        assertThat(result.aggregateVersion()).isEqualTo(1);
        assertThat(result.contentHash()).matches("[0-9a-f]{64}");

        Map<String, Object> article = jdbc.queryForMap("""
                SELECT "status"::text AS "status",
                       "workflowStatus"::text AS "workflowStatus",
                       "currentRevisionId", "publishedRevisionId",
                       "approvedRevisionId", "scheduledRevisionId",
                       "aggregateVersion", "slug"
                FROM "Article" WHERE "id" = ?
                """,
                result.articleId());
        assertThat(article.get("status")).isEqualTo("DRAFT");
        assertThat(article.get("workflowStatus")).isEqualTo("DRAFT");
        assertThat(article.get("currentRevisionId")).isEqualTo(result.revisionId());
        assertThat(article.get("publishedRevisionId")).isNull();
        assertThat(article.get("approvedRevisionId")).isNull();
        assertThat(article.get("scheduledRevisionId")).isNull();
        assertThat(article.get("slug")).isEqualTo("first-draft");
        assertThat(((Number) article.get("aggregateVersion")).longValue()).isEqualTo(1);

        Map<String, Object> revision = jdbc.queryForMap("""
                SELECT "revisionNumber", "title", "body", "contentHash",
                       "createdByUserId", "authorId"
                FROM "ArticleRevision" WHERE "id" = ?
                """,
                result.revisionId());
        assertThat(((Number) revision.get("revisionNumber")).intValue()).isEqualTo(1);
        assertThat(revision.get("title")).isEqualTo("A complete first draft");
        assertThat(revision.get("body").toString()).contains("## Materials");
        assertThat(revision.get("contentHash").toString().trim()).isEqualTo(result.contentHash());
        assertThat(revision.get("createdByUserId")).isEqualTo(fixture.userId());
        assertThat(count("ArticleContributorAssignment", "articleId", result.articleId())).isEqualTo(1);
        assertThat(count("EditorialAuditEvent", "articleId", result.articleId())).isEqualTo(1);
        assertThat(count("TransactionalOutbox", "aggregateId", result.articleId())).isEqualTo(1);
    }

    @Test
    void editorCanCreateDraftWithoutInventingContributorAssignment() {
        Fixture fixture = fixture("EDITOR");
        CreateArticleResult result = create(fixture, "create-editor-1", "Editorial desk draft");

        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(count("ArticleRevision", "articleId", result.articleId())).isEqualTo(1);
        assertThat(count("ArticleContributorAssignment", "articleId", result.articleId())).isZero();
        assertThat(count("EditorialAuditEvent", "articleId", result.articleId())).isEqualTo(1);
    }

    @Test
    void idempotentCreateRetryReturnsTheSameArticleWithoutDuplicatingSideEffects() {
        Fixture fixture = fixture("AUTHOR");
        CreateArticleCommand command = command("same-create-key", "Idempotent draft");
        VerifiedEditorialActor actor = new VerifiedEditorialActor(fixture.userId());

        CreateArticleResult first = service.createDraft(actor, fixture.publicationId(), command);
        CreateArticleResult replay = service.createDraft(actor, fixture.publicationId(), command);

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.articleId()).isEqualTo(first.articleId());
        assertThat(replay.revisionId()).isEqualTo(first.revisionId());
        assertThat(count("Article", "id", first.articleId())).isEqualTo(1);
        assertThat(count("ArticleRevision", "articleId", first.articleId())).isEqualTo(1);
        assertThat(count("EditorialAuditEvent", "articleId", first.articleId())).isEqualTo(1);
        assertThat(count("TransactionalOutbox", "aggregateId", first.articleId())).isEqualTo(1);
    }

    @Test
    void idempotencyKeyCannotBeReusedForDifferentContent() {
        Fixture fixture = fixture("EDITOR");
        VerifiedEditorialActor actor = new VerifiedEditorialActor(fixture.userId());
        service.createDraft(actor, fixture.publicationId(), command("same-create-key", "First title"));

        assertViolation(
                () -> service.createDraft(
                        actor,
                        fixture.publicationId(),
                        command("same-create-key", "Different title")),
                WorkflowErrorCode.IDEMPOTENCY_KEY_REUSED);
        assertThat(count("Article", "publicationId", fixture.publicationId())).isEqualTo(1);
    }

    @Test
    void authorWithoutActivePublicationMembershipCannotCreate() {
        Fixture fixture = fixture("AUTHOR");
        jdbc.update("""
                UPDATE "PublicationMembership"
                SET "status" = 'SUSPENDED'
                WHERE "userId" = ? AND "publicationId" = ?
                """,
                fixture.userId(),
                fixture.publicationId());

        assertViolation(
                () -> create(fixture, "suspended-author", "Should not exist"),
                WorkflowErrorCode.MEMBERSHIP_REQUIRED);
        assertThat(count("Article", "publicationId", fixture.publicationId())).isZero();
    }

    @Test
    void duplicateSlugIsRejectedWithinTheSamePublication() {
        Fixture fixture = fixture("EDITOR");
        create(fixture, "first-slug", "First article");
        assertViolation(
                () -> service.createDraft(
                        new VerifiedEditorialActor(fixture.userId()),
                        fixture.publicationId(),
                        new CreateArticleCommand("duplicate-slug", content("Another article", "first-draft"))),
                WorkflowErrorCode.INVALID_CONTENT);
        assertThat(count("Article", "publicationId", fixture.publicationId())).isEqualTo(1);
    }

    @Test
    void sameSlugCanBeUsedInDifferentPublications() {
        Fixture first = fixture("EDITOR");
        Fixture second = fixture("EDITOR");
        CreateArticleResult a = create(first, "different-pub-a", "Same title across publications");
        CreateArticleResult b = service.createDraft(
                new VerifiedEditorialActor(second.userId()),
                second.publicationId(),
                new CreateArticleCommand("different-pub-b", content("Same title across publications", "first-draft")));

        assertThat(a.articleId()).isNotEqualTo(b.articleId());
        assertThat(a.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(b.status()).isEqualTo(ArticleStatus.DRAFT);
    }

    private CreateArticleResult create(Fixture fixture, String key, String title) {
        return service.createDraft(
                new VerifiedEditorialActor(fixture.userId()),
                fixture.publicationId(),
                command(key, title));
    }

    private CreateArticleCommand command(String key, String title) {
        return new CreateArticleCommand(key, content(title, "first-draft"));
    }

    private ArticleRevisionContent content(String title, String slug) {
        return new ArticleRevisionContent(
                slug,
                title,
                "A complete editorial deck for the new draft",
                "Culture",
                List.of("Culture", "Design"),
                "An opening paragraph for the new draft.\n\n## Materials\n\nA detailed paragraph about materials and making.",
                "https://images.example.test/create-hero.jpg",
                "A carefully composed editorial hero photograph",
                "Photographer / EDITION",
                List.of(new ArticleRevisionContent.GalleryImage(
                        "https://images.example.test/create-gallery.jpg",
                        "A close detail of the editorial subject",
                        "Gallery photographer / EDITION")),
                Map.of("description", "A complete first draft"),
                4,
                false);
    }

    private Fixture fixture(String role) {
        String suffix = token();
        String userId = "usr_" + suffix;
        String publicationId = "pub_" + suffix;

        jdbc.update("""
                INSERT INTO "User" ("id", "email", "name", "role", "passwordHash")
                VALUES (?, ?, 'Create Article User', ?::"UserRole", 'scrypt$fixture')
                """,
                userId,
                suffix + "@create.example",
                role);
        jdbc.update("""
                INSERT INTO "OrganizationMembership" (
                    "id", "organizationId", "userId", "role", "status"
                ) VALUES (?, 'org_legacy_edition', ?, 'MEMBER', 'ACTIVE')
                """,
                "orgmem_" + suffix,
                userId);
        jdbc.update("""
                INSERT INTO "Publication" (
                    "id", "slug", "name", "organizationId", "timeZone", "timeZoneConfirmedAt"
                ) VALUES (?, ?, 'Create Article Publication', 'org_legacy_edition',
                          'Europe/London', CURRENT_TIMESTAMP)
                """,
                publicationId,
                "create-" + suffix);
        jdbc.update("""
                INSERT INTO "PublicationMembership" (
                    "id", "organizationId", "publicationId", "userId", "role", "status"
                ) VALUES (?, 'org_legacy_edition', ?, ?, ?::"PublicationRole", 'ACTIVE')
                """,
                "mem_" + suffix,
                publicationId,
                userId,
                role);
        return new Fixture(userId, publicationId);
    }

    private long count(String table, String column, String id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE \"" + column + "\" = ?",
                Long.class,
                id);
    }

    private void assertViolation(ThrowableAssert.ThrowingCallable callable, WorkflowErrorCode code) {
        assertThatThrownBy(callable)
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode()).isEqualTo(code));
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Fixture(String userId, String publicationId) {
    }
}
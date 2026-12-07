package com.edition.editorial.reader;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
@Transactional
class PublishedArticleQueryServiceIntegrationTest {

    @Autowired
    private PublishedArticleQueryService queryService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void readerUsesPublishedRevisionPointerAndFrozenBylineNotNewerDraft() {
        Fixture fixture = fixture();

        PublishedArticle result = queryService.findBySlug(fixture.publicationSlug(), "approved-version");
        assertThat(result).isNotNull();
        assertThat(result.title()).isEqualTo("Approved immutable headline");
        assertThat(result.body()).contains("Approved revision body");
        assertThat(result.heroAlt()).isEqualTo("The image alt text from the approved revision");
        assertThat(result.author().name()).isEqualTo("Byline at approval");
        assertThat(result.author().slug()).isEqualTo("author-at-approval");
        assertThat(result.tags()).containsExactly("Culture");
        assertThat(result.status()).isEqualTo("PUBLISHED");

        PublishedArticlePage page = queryService.list(
                fixture.publicationSlug(), "Culture", "Culture", "approved immutable", 24);
        assertThat(page.items()).extracting(PublishedArticle::id).containsExactly(fixture.articleId());
        assertThat(page.items().getFirst().title()).isEqualTo("Approved immutable headline");
        assertThat(page.publicationEpoch()).isEqualTo(5);
    }

    @Test
    void draftsAndScheduledArticlesWithoutPublishedPointersAreNeverReaderVisible() {
        Fixture fixture = fixture();

        assertThat(queryService.findBySlug(fixture.publicationSlug(), "working-draft")).isNull();
        assertThat(queryService.findBySlug(fixture.publicationSlug(), "scheduled-story")).isNull();

        PublishedArticlePage page = queryService.list(
                fixture.publicationSlug(), null, null, null, 48);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().slug()).isEqualTo("approved-version");
    }

    @Test
    void unknownPublicationIsDistinguishedFromAnEmptyPublication() {
        Fixture fixture = fixture();
        assertThat(queryService.publicationExists(fixture.publicationSlug())).isTrue();
        assertThat(queryService.publicationExists("missing-publication-" + token())).isFalse();
    }

    private Fixture fixture() {
        String suffix = token();
        String publicationId = "pub_" + suffix;
        String publicationSlug = "reader-" + suffix;
        String authorId = "aut_" + suffix;
        String articleId = "art_" + suffix;
        String publishedRevisionId = "rev_" + suffix + "_published";
        String draftRevisionId = "rev_" + suffix + "_draft";
        String publishedAt = "2026-12-01T09:00:00Z";

        jdbc.update("""
                INSERT INTO "Publication" (
                    "id", "slug", "name", "organizationId", "timeZone", "timeZoneConfirmedAt"
                ) VALUES (?, ?, 'Reader fixture publication',
                          'org_legacy_edition', 'UTC', CURRENT_TIMESTAMP)
                """,
                publicationId,
                publicationSlug);
        jdbc.update("""
                INSERT INTO "PublicationCacheEpoch" ("publicationId", "epoch")
                VALUES (?, 5)
                """,
                publicationId);
        jdbc.update("""
                INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                VALUES (?, 'current-author-profile', 'Current author profile',
                        'Contributor', 'Current profile bio', 'https://images.example.test/current-avatar.jpg')
                """,
                authorId);

        insertRevision(
                publishedRevisionId,
                articleId,
                "approved-version",
                "Approved immutable headline",
                "The approved deck",
                "Approved revision body. This is the only public copy.",
                "The image alt text from the approved revision",
                "Byline at approval",
                "author-at-approval",
                "Historic role",
                "Historic bio",
                "https://images.example.test/approval-avatar.jpg",
                Timestamp.from(Instant.parse(publishedAt)));
        insertRevision(
                draftRevisionId,
                articleId,
                "working-draft",
                "Newer unapproved draft headline",
                "Private draft deck",
                "Private draft body that must not appear to readers.",
                "Private draft image alt text",
                "Current author profile",
                "current-author-profile",
                "Contributor",
                "Current profile bio",
                "https://images.example.test/current-avatar.jpg",
                Timestamp.from(Instant.parse("2026-12-07T10:00:00Z")));

        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "scheduledRevisionId",
                    "workflowStatus"
                ) VALUES (
                    ?, 'working-draft', 'Mutable current projection', 'Current deck',
                    'Culture', ARRAY['Culture'], '[]'::jsonb,
                    'https://images.example.test/current.jpg', 'Mutable projection image alt',
                    'Current projection credit', 3, false,
                    'PUBLISHED', 'Mutable projection content.',
                    ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
                    ?, ?, 2, ?, ?, ?, NULL, 'DRAFT'
                )
                """,
                articleId,
                Timestamp.from(Instant.parse(publishedAt)),
                publicationId,
                authorId,
                draftRevisionId,
                publishedRevisionId,
                publishedRevisionId);

        String draftOnlyId = "art_" + token();
        String draftOnlyRevisionId = "rev_" + token();
        insertRevision(
                draftOnlyRevisionId,
                draftOnlyId,
                "scheduled-story",
                "Scheduled headline",
                "Scheduled deck",
                "Scheduled body.",
                "Scheduled alt text",
                "Current author profile",
                "current-author-profile",
                "Contributor",
                "Current profile bio",
                "https://images.example.test/current-avatar.jpg",
                Timestamp.from(Instant.parse("2026-12-07T10:00:00Z")));
        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "scheduledRevisionId",
                    "workflowStatus"
                ) VALUES (
                    ?, 'scheduled-story', 'Scheduled headline', 'Scheduled deck',
                    'Culture', ARRAY['Culture'], '[]'::jsonb,
                    'https://images.example.test/scheduled.jpg', 'Scheduled alt text',
                    'Scheduled credit', 3, false,
                    'SCHEDULED', 'Scheduled body.', NULL,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
                    ?, ?, 1, ?, NULL, NULL, ?, 'SCHEDULED'
                )
                """,
                draftOnlyId,
                publicationId,
                authorId,
                draftOnlyRevisionId,
                draftOnlyRevisionId);

        return new Fixture(publicationSlug, articleId);
    }

    private void insertRevision(
            String revisionId,
            String articleId,
            String slug,
            String title,
            String dek,
            String body,
            String heroAlt,
            String authorName,
            String authorSlug,
            String authorRole,
            String authorBio,
            String authorAvatar,
            Timestamp createdAt) {
        jdbc.update("""
                INSERT INTO "ArticleRevision" (
                    "id", "articleId", "revisionNumber", "slug", "title", "dek",
                    "category", "tags", "body", "heroImage", "heroAlt", "imageCredit",
                    "galleryImages", "readMinutes", "featured", "seoMetadata",
                    "contentFormatVersion", "contentHash", "authorId",
                    "authorName", "authorSlug", "authorRole", "authorBio", "authorAvatar",
                    "createdByUserId", "createdByLabel", "createdAt"
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, 'Culture', ARRAY['Culture'], ?,
                    'https://images.example.test/reader.jpg', ?, 'Photographer / EDITION',
                    '[{"src":"https://images.example.test/gallery.jpg","alt":"A gallery image description","credit":"Gallery photographer"}]'::jsonb,
                    4, false, '{}'::jsonb, 1, ?, ?, ?, ?, ?, ?, ?, NULL, 'reader-fixture', ?
                )
                """,
                revisionId,
                articleId,
                slug.endsWith("draft") ? 2 : 1,
                slug,
                title,
                dek,
                body,
                heroAlt,
                "e".repeat(64),
                "aut_reader_fixture",
                authorName,
                authorSlug,
                authorRole,
                authorBio,
                authorAvatar,
                createdAt);
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Fixture(String publicationSlug, String articleId) {
    }
}
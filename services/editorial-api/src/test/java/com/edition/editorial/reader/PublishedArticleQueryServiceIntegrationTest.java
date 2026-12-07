package com.edition.editorial.reader;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
@Transactional
class PublishedArticleQueryServiceIntegrationTest {

    @Autowired
    private PublishedArticleQueryService queryService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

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
        assertThat(result.galleryImages()).hasSize(1);
        assertThat(result.status()).isEqualTo("PUBLISHED");

        PublishedArticlePage page = queryService.list(
                fixture.publicationSlug(), "Culture", "Culture", "approved immutable", 24);
        assertThat(page.items()).extracting(PublishedArticle::id).containsExactly(fixture.articleId());
        assertThat(page.items().getFirst().title()).isEqualTo("Approved immutable headline");
        assertThat(page.publicationEpoch()).isEqualTo(5);

        PublishedArticlePage nextPage = queryService.list(
                fixture.publicationSlug(), "Culture", "Culture", "approved immutable", 24, 1);
        assertThat(nextPage.items()).isEmpty();
        assertThat(nextPage.publicationEpoch()).isEqualTo(5);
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
    void publicHttpEndpointReturnsOnlyThePublishedImmutableRevision() throws Exception {
        Fixture fixture = fixture();

        mockMvc.perform(get(
                        "/public/v1/publications/{publicationSlug}/articles/{articleSlug}",
                        fixture.publicationSlug(),
                        "approved-version"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.title").value("Approved immutable headline"))
                .andExpect(jsonPath("$.author.name").value("Byline at approval"))
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        mockMvc.perform(get(
                        "/public/v1/publications/{publicationSlug}/articles/{articleSlug}",
                        fixture.publicationSlug(),
                        "scheduled-story"))
                .andExpect(status().isNotFound());
    }

    @Test
    void publicHttpListEndpointExposesBoundedOffsetAndCacheEpoch() throws Exception {
        Fixture fixture = fixture();

        mockMvc.perform(get(
                        "/public/v1/publications/{publicationSlug}/articles",
                        fixture.publicationSlug())
                        .param("limit", "24")
                        .param("offset", "0"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].slug").value("approved-version"))
                .andExpect(jsonPath("$.publicationEpoch").value(5));

        mockMvc.perform(get(
                        "/public/v1/publications/{publicationSlug}/articles",
                        fixture.publicationSlug())
                        .param("limit", "24")
                        .param("offset", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.publicationEpoch").value(5));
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
        String scheduledArticleId = "art_" + token();
        String scheduledRevisionId = "rev_" + token();
        Instant publishedAt = Instant.parse("2026-12-01T09:00:00Z");

        jdbc.update("""
                INSERT INTO "Publication" (
                    "id", "slug", "name", "organizationId", "timeZone", "timeZoneConfirmedAt"
                ) VALUES (?, ?, 'Reader fixture publication',
                          'org_legacy_edition', 'UTC', CURRENT_TIMESTAMP)
                """,
                publicationId,
                publicationSlug);
        jdbc.update("""
                UPDATE "PublicationCacheEpoch"
                SET "epoch" = 5
                WHERE "publicationId" = ?
                """,
                publicationId);
        jdbc.update("""
                INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                VALUES (?, 'current-author-profile', 'Current author profile',
                        'Contributor', 'Current profile bio', 'https://images.example.test/current-avatar.jpg')
                """,
                authorId);

        // The row's mutable projection/current pointer represents a newer draft.
        // The public pointer deliberately stays on the older, approved revision.
        insertArticle(
                articleId,
                publicationId,
                authorId,
                "working-draft",
                "Mutable current projection",
                "Current deck",
                "PUBLISHED",
                "DRAFT",
                Timestamp.from(publishedAt),
                draftRevisionId,
                publishedRevisionId,
                publishedRevisionId,
                null);
        insertRevision(
                publishedRevisionId, articleId, authorId, 1, "approved-version",
                "Approved immutable headline", "The approved deck",
                "Approved revision body. This is the only public copy.",
                "The image alt text from the approved revision",
                "Byline at approval", "author-at-approval", "Historic role",
                "Historic bio", "https://images.example.test/approval-avatar.jpg",
                Timestamp.from(publishedAt));
        insertRevision(
                draftRevisionId, articleId, authorId, 2, "working-draft",
                "Newer unapproved draft headline", "Private draft deck",
                "Private draft body that must not appear to readers.",
                "Private draft image alt text",
                "Current author profile", "current-author-profile", "Contributor",
                "Current profile bio", "https://images.example.test/current-avatar.jpg",
                Timestamp.from(Instant.parse("2026-12-07T10:00:00Z")));

        insertArticle(
                scheduledArticleId,
                publicationId,
                authorId,
                "scheduled-story",
                "Scheduled headline",
                "Scheduled deck",
                "SCHEDULED",
                "SCHEDULED",
                null,
                scheduledRevisionId,
                null,
                null,
                scheduledRevisionId);
        insertRevision(
                scheduledRevisionId, scheduledArticleId, authorId, 1, "scheduled-story",
                "Scheduled headline", "Scheduled deck", "Scheduled body.",
                "Scheduled alt text",
                "Current author profile", "current-author-profile", "Contributor",
                "Current profile bio", "https://images.example.test/current-avatar.jpg",
                Timestamp.from(Instant.parse("2026-12-07T10:00:00Z")));

        return new Fixture(publicationSlug, articleId);
    }

    private void insertArticle(
            String articleId,
            String publicationId,
            String authorId,
            String slug,
            String title,
            String dek,
            String status,
            String workflowStatus,
            Timestamp publishedAt,
            String currentRevisionId,
            String publishedRevisionId,
            String approvedRevisionId,
            String scheduledRevisionId) {
        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "scheduledRevisionId",
                    "workflowStatus"
                ) VALUES (
                    ?, ?, ?, ?, 'Culture', ARRAY['Culture'], '[]'::jsonb,
                    'https://images.example.test/current.jpg', 'Mutable projection image alt',
                    'Current projection credit', 3, false,
                    ?::"ArticleStatus", 'Mutable projection content.', ?,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
                    ?, ?, 2, ?, ?, ?, ?, ?::"ArticleStatus"
                )
                """,
                articleId,
                slug,
                title,
                dek,
                status,
                publishedAt,
                publicationId,
                authorId,
                currentRevisionId,
                publishedRevisionId,
                approvedRevisionId,
                scheduledRevisionId,
                workflowStatus);
    }

    private void insertRevision(
            String revisionId,
            String articleId,
            String authorId,
            int revisionNumber,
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
                revisionNumber,
                slug,
                title,
                dek,
                body,
                heroAlt,
                "e".repeat(64),
                authorId,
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
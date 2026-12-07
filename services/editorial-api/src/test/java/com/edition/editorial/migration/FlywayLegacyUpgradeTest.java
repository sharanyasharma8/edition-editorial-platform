package com.edition.editorial.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
class FlywayLegacyUpgradeTest {

    @Autowired
    private DataSource dataSource;

    @Test
    void upgradesPopulatedLegacyDataWithoutReplacingIdentifiersOrInventingOldHistory() throws Exception {
        String schema = "edition_legacy_" + UUID.randomUUID().toString().replace("-", "");
        createSchema(schema);

        try {
            migrateToLegacyV1(schema);
            insertLegacyFixtures(schema);
            migrateToLatest(schema);

            JdbcTemplate jdbc = new JdbcTemplate(dataSource);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Publication"
                    WHERE "id" IN ('clxlegacypublicationedit01', 'clxlegacypublicationform01')
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Article"
                    WHERE "id" IN ('clxlegacyarticlepublished01', 'clxlegacyarticlescheduled01')
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "ArticleRevision"
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Article" a
                    JOIN "ArticleRevision" r
                      ON r."articleId" = a."id"
                     AND r."id" = a."currentRevisionId"
                    WHERE a."currentRevisionId" = 'rev_legacy_clxlegacyarticlepublished01'
                      AND r."title" = 'Published before migration'
                      AND r."heroAlt" = 'A verified editorial photograph'
                      AND r."imageCredit" = 'Photographer / agency'
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "ArticleRevision"
                    WHERE "authorId" = 'clxlegacyauthor01'
                      AND "authorName" = 'Legacy Author'
                      AND "authorSlug" = 'legacy-author'
                      AND "authorRole" = 'Contributor'
                      AND "authorBio" = 'Existing byline retained'
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Article"
                    WHERE "id" = 'clxlegacyarticlepublished01'
                      AND "publishedRevisionId" = "approvedRevisionId"
                      AND "publishedRevisionId" = "currentRevisionId"
                      AND "status" = 'PUBLISHED'
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Article"
                    WHERE "id" = 'clxlegacyarticlepublished01'
                      AND "status" = 'PUBLISHED'
                      AND "workflowStatus" = 'PUBLISHED'
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Article"
                    WHERE "id" = 'clxlegacyarticlescheduled01'
                      AND "workflowStatus" = 'SCHEDULED'
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "ArticleRevisionApproval"
                    WHERE "articleId" = 'clxlegacyarticlepublished01'
                      AND "source" = 'LEGACY_PUBLISHED_STATE'
                      AND "reviewerUserId" IS NULL
                      AND "note" LIKE 'Baseline inferred%'
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Article"
                    WHERE "id" = 'clxlegacyarticlescheduled01'
                      AND "status" = 'SCHEDULED'
                      AND "scheduledAt" = TIMESTAMP '2026-12-31 12:30:00'
                      AND "scheduledRevisionId" IS NULL
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"ScheduledPublicationJob\"")).isZero();

            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"PublicationMembership\"")).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Publication"
                    WHERE "organizationId" = 'org_legacy_edition'
                      AND "timeZone" = 'UTC'
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "Publication"
                    WHERE "timeZoneConfirmedAt" IS NULL
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "OrganizationMembership"
                    WHERE "organizationId" = 'org_legacy_edition'
                      AND "userId" = 'clxlegacyusereditor01'
                      AND "role" = 'MEMBER'
                      AND "status" = 'ACTIVE'
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "OrganizationMembership"
                    WHERE "organizationId" = 'org_legacy_edition'
                      AND "userId" = 'clxlegacyuserauthor01'
                      AND "role" = 'MEMBER'
                      AND "status" = 'ACTIVE'
                    """)).isEqualTo(1);

            // The legacy global AUTHOR role does not prove publication access.
            // An administrator must explicitly grant a publication membership.
            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "PublicationMembership"
                    WHERE "userId" = 'clxlegacyuserauthor01'
                    """)).isZero();

            // Legacy partial history is retained as-is, not recast as a full revision.
            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "ArticleVersion"
                    WHERE "articleId" = 'clxlegacyarticlepublished01'
                      AND "title" = 'Earlier partial legacy snapshot'
                      AND "body" = 'Earlier body only'
                    """)).isEqualTo(1);

            // Existing media metadata is retained as shared legacy media. No tenant
            // assignment is guessed from an arbitrary article URL reference.
            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "MediaAsset"
                    WHERE "id" = 'clxlegacymediaasset01'
                      AND "alt" = 'A library image'
                      AND "credit" = 'Image desk'
                      AND "organizationId" IS NULL
                      AND "publicationId" IS NULL
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "MediaAsset"
                    WHERE "id" = 'clxlegacymediaasset01'
                      AND "data" IS NULL
                    """)).isEqualTo(1);

            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"TransactionalOutbox\"")).isZero();
            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"PublicationCacheEpoch\"")).isEqualTo(2);
            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "PublicationCacheEpoch"
                    WHERE "epoch" = 0
                    """)).isEqualTo(2);

            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"ServiceRequestNonce\"")).isZero();
            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"EditorialAuditEvent\"")).isZero();

            assertThat(queryLong(jdbc, schema, """
                    SELECT COUNT(*) FROM "flyway_schema_history"
                    WHERE "success" = TRUE AND "version" IN ('1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11')
                    """ )).isEqualTo(11);

            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"RateLimitBucket\"")).isZero();

            // No reliable legacy Author-profile-to-User identity mapping exists.
            // Ownership must be assigned explicitly; migration does not guess.
            assertThat(queryLong(jdbc, schema,
                    "SELECT COUNT(*) FROM \"ArticleContributorAssignment\"")).isZero();

            assertRevisionCannotBeMutated(schema);
            assertLegacyVersionCannotBeMutated(schema);
        } finally {
            dropSchema(schema);
        }
    }

    private void createSchema(String schema) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA \"" + schema + "\"");
        }
    }

    private void migrateToLegacyV1(String schema) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("1"))
                .load()
                .migrate();
    }

    private void migrateToLatest(String schema) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private void insertLegacyFixtures(String schema) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            connection.setSchema(schema);

            statement.executeUpdate("""
                    INSERT INTO "Publication" ("id", "slug", "name")
                    VALUES
                      ('clxlegacypublicationedit01', 'edit', 'THE EDIT'),
                      ('clxlegacypublicationform01', 'form', 'FORM')
                    """);

            statement.executeUpdate("""
                    INSERT INTO "User" ("id", "email", "name", "role", "passwordHash")
                    VALUES
                    (
                      'clxlegacyusereditor01',
                      'editor@legacy.example',
                      'Legacy Editor',
                      'EDITOR',
                      'scrypt$legacy-editor-fixture-hash'
                    ),
                    (
                      'clxlegacyuserauthor01',
                      'author@legacy.example',
                      'Legacy Author User',
                      'AUTHOR',
                      'scrypt$legacy-author-fixture-hash'
                    )
                    """);

            statement.executeUpdate("""
                    INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                    VALUES (
                      'clxlegacyauthor01',
                      'legacy-author',
                      'Legacy Author',
                      'Contributor',
                      'Existing byline retained',
                      ''
                    )
                    """);

            statement.executeUpdate("""
                    INSERT INTO "Article" (
                      "id", "slug", "title", "dek", "category", "tags",
                      "galleryImages", "heroImage", "heroAlt", "imageCredit",
                      "readMinutes", "featured", "status", "body",
                      "scheduledAt", "publishedAt", "createdAt", "updatedAt",
                      "publicationId", "authorId"
                    )
                    VALUES
                    (
                      'clxlegacyarticlepublished01',
                      'published-story',
                      'Published before migration',
                      'A published deck',
                      'Culture',
                      ARRAY['Culture']::TEXT[],
                      '[]'::JSONB,
                      'https://images.example.test/published.jpg',
                      'A verified editorial photograph',
                      'Photographer / agency',
                      5,
                      TRUE,
                      'PUBLISHED',
                      'A body that is currently published.',
                      NULL,
                      TIMESTAMP '2026-12-01 09:00:00',
                      TIMESTAMP '2026-11-01 00:00:00',
                      TIMESTAMP '2026-12-01 09:00:00',
                      'clxlegacypublicationedit01',
                      'clxlegacyauthor01'
                    ),
                    (
                      'clxlegacyarticlescheduled01',
                      'scheduled-story',
                      'Scheduled before migration',
                      'A scheduled deck',
                      'Design',
                      ARRAY['Design']::TEXT[],
                      '[]'::JSONB,
                      'https://images.example.test/scheduled.jpg',
                      'A scheduled editorial photograph',
                      'Photographer / agency',
                      4,
                      FALSE,
                      'SCHEDULED',
                      'A body awaiting publication.',
                      TIMESTAMP '2026-12-31 12:30:00',
                      NULL,
                      TIMESTAMP '2026-11-02 00:00:00',
                      TIMESTAMP '2026-12-02 00:00:00',
                      'clxlegacypublicationform01',
                      'clxlegacyauthor01'
                    )
                    """);

            statement.executeUpdate("""
                    INSERT INTO "ArticleVersion" ("id", "articleId", "title", "dek", "body", "savedBy")
                    VALUES (
                      'clxlegacyversion01',
                      'clxlegacyarticlepublished01',
                      'Earlier partial legacy snapshot',
                      'Earlier deck only',
                      'Earlier body only',
                      'Legacy Editor'
                    )
                    """);

            statement.executeUpdate("""
                    INSERT INTO "MediaAsset" (
                      "id", "url", "alt", "credit", "name", "mime", "bytes", "uploadedBy"
                    )
                    VALUES (
                      'clxlegacymediaasset01',
                      'https://images.example.test/library.jpg',
                      'A library image',
                      'Image desk',
                      'Legacy library image',
                      'image/jpeg',
                      1024,
                      'Legacy Editor'
                    )
                    """);
            connection.setSchema("public");
        }
    }

    private long queryLong(JdbcTemplate jdbc, String schema, String sql) {
        char quote = '"';
        String qualifiedSql = sql
                .replace("FROM " + quote, "FROM " + quote + schema + quote + "." + quote)
                .replace("JOIN " + quote, "JOIN " + quote + schema + quote + "." + quote);
        return jdbc.queryForObject(qualifiedSql, Long.class);
    }

    private void assertRevisionCannotBeMutated(String schema) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            connection.setSchema(schema);
            boolean rejected = false;
            try {
                statement.executeUpdate("""
                        UPDATE "ArticleRevision"
                        SET "title" = 'Attempted revision mutation'
                        WHERE "id" = 'rev_legacy_clxlegacyarticlepublished01'
                        """);
            } catch (SQLException exception) {
                rejected = "55000".equals(exception.getSQLState());
            }
            assertThat(rejected).as("revision rows must be immutable").isTrue();
            connection.setSchema("public");
        }
    }

    private void assertLegacyVersionCannotBeMutated(String schema) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            connection.setSchema(schema);
            boolean rejected = false;
            try {
                statement.executeUpdate("""
                        UPDATE "ArticleVersion"
                        SET "title" = 'Attempted legacy history mutation'
                        WHERE "id" = 'clxlegacyversion01'
                        """);
            } catch (SQLException exception) {
                rejected = "55000".equals(exception.getSQLState());
            }
            assertThat(rejected).as("legacy revision history must be immutable").isTrue();
            connection.setSchema("public");
        }
    }

    private void dropSchema(String schema) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            connection.setSchema("public");
            statement.execute("DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE");
        }
    }
}

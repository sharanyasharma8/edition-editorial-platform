package com.edition.editorial.migration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
class FlywayCleanDatabaseTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void appliesTheLegacyCompatibleSchemaAndPreservesTextIdentifiers() {
        Integer legacyTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (
                    'Publication', 'User', 'Author', 'Article', 'ArticleVersion', 'MediaAsset'
                  )
                """, Integer.class);

        assertThat(legacyTableCount).isEqualTo(6);

        String articleIdType = jdbcTemplate.queryForObject("""
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'Article'
                  AND column_name = 'id'
                """, String.class);

        assertThat(articleIdType).isEqualTo("text");

        Integer successfulMigrations = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM public.flyway_schema_history
                WHERE success = TRUE AND version IN ('1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11')
                """, Integer.class);

        assertThat(successfulMigrations).isEqualTo(11);

        Integer rateLimitBucketTable = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name = 'RateLimitBucket'
                """, Integer.class);
        assertThat(rateLimitBucketTable).isEqualTo(1);

        String mediaByteStorageType = jdbcTemplate.queryForObject("""
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'MediaAsset'
                  AND column_name = 'data'
                """, String.class);
        assertThat(mediaByteStorageType).isEqualTo("bytea");

        Integer fullRevisionColumns = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'ArticleRevision'
                  AND column_name IN (
                    'slug', 'title', 'dek', 'category', 'tags', 'body',
                    'heroImage', 'heroAlt', 'imageCredit', 'galleryImages',
                    'readMinutes', 'featured', 'seoMetadata', 'contentHash',
                    'authorName', 'authorSlug', 'authorRole', 'authorBio', 'authorAvatar'
                  )
                """, Integer.class);

        assertThat(fullRevisionColumns).isEqualTo(19);

        Integer authorSnapshotColumns = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'ArticleRevision'
                  AND column_name IN (
                    'authorName', 'authorSlug', 'authorRole', 'authorBio', 'authorAvatar'
                  )
                  AND is_nullable = 'NO'
                """, Integer.class);
        assertThat(authorSnapshotColumns).isEqualTo(5);

        Integer tenantTables = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (
                    'Organization', 'OrganizationMembership', 'PublicationMembership',
                    'PublicationInvitation', 'UserSession', 'ArticleRevision', 'ArticleRevisionApproval',
                    'ScheduledPublicationJob', 'TransactionalOutbox',
                    'OutboxConsumerReceipt', 'EditorialAuditEvent', 'CommandIdempotency', 'ArticleContributorAssignment', 'ServiceRequestNonce', 'PublicationCacheEpoch'
                  )
                """, Integer.class);

        assertThat(tenantTables).isEqualTo(15);

        Integer deferredRevisionPointers = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.table_constraints
                WHERE table_schema = 'public'
                  AND table_name = 'Article'
                  AND constraint_name IN (
                    'Article_currentRevision_fkey', 'Article_publishedRevision_fkey',
                    'Article_approvedRevision_fkey', 'Article_scheduledRevision_fkey'
                  )
                  AND is_deferrable = 'YES'
                  AND initially_deferred = 'YES'
                """, Integer.class);

        assertThat(deferredRevisionPointers).isEqualTo(4);

        Integer assignmentMembershipForeignKey = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.table_constraints
                WHERE table_schema = 'public'
                  AND table_name = 'ArticleContributorAssignment'
                  AND constraint_name = 'ArticleContributorAssignment_membership_fkey'
                  AND constraint_type = 'FOREIGN KEY'
                """, Integer.class);

        assertThat(assignmentMembershipForeignKey).isEqualTo(1);

        String publicationTimeZoneType = jdbcTemplate.queryForObject("""
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'Publication'
                  AND column_name = 'timeZone'
                """, String.class);

        assertThat(publicationTimeZoneType).isEqualTo("character varying");

        String workflowStatusType = jdbcTemplate.queryForObject("""
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'Article'
                  AND column_name = 'workflowStatus'
                """, String.class);

        assertThat(workflowStatusType).isEqualTo("USER-DEFINED");

        Integer seededRevisionCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.\"ArticleRevision\"", Integer.class);
        assertThat(seededRevisionCount).isZero();

        jdbcTemplate.update("""
                INSERT INTO public."Publication" (
                    "id", "slug", "name", "organizationId"
                ) VALUES (
                    'publication_created_after_v8', 'created-after-v8',
                    'Publication Created After V8', 'org_legacy_edition'
                )
                """);
        Long newPublicationEpoch = jdbcTemplate.queryForObject("""
                SELECT "epoch"
                FROM public."PublicationCacheEpoch"
                WHERE "publicationId" = 'publication_created_after_v8'
                """, Long.class);
        assertThat(newPublicationEpoch).isZero();
    }
}

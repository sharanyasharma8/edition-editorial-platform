package com.edition.editorial.scheduling;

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

import com.edition.editorial.outbox.EditorialOutboxWorker;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "edition.workers.enabled=true")
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
@Transactional
class EditorialBackgroundWorkersIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EditorialSchedulerWorker scheduler;

    @Autowired
    private EditorialOutboxWorker outbox;

    @Test
    void dueJobPublishesOnlyTheExactCurrentHumanApprovedRevision() {
        Fixture fixture = fixture(true);
        String owner = "scheduler-integration-" + token();
        String jobId = insertLeasedJob(fixture, owner, Instant.now().minusSeconds(30));

        boolean published = scheduler.processLeasedJob(jobId, owner);

        assertThat(published).isTrue();
        assertThat(jdbc.queryForMap("""
                SELECT "status"::text AS "status",
                       "workflowStatus"::text AS "workflowStatus",
                       "currentRevisionId", "approvedRevisionId",
                       "scheduledRevisionId", "publishedRevisionId",
                       "title", "aggregateVersion"
                FROM "Article" WHERE "id" = ?
                """, fixture.articleId())).satisfies(article -> {
            assertThat(article.get("status")).isEqualTo("PUBLISHED");
            assertThat(article.get("workflowStatus")).isEqualTo("PUBLISHED");
            assertThat(article.get("currentRevisionId")).isEqualTo(fixture.revisionId());
            assertThat(article.get("approvedRevisionId")).isEqualTo(fixture.revisionId());
            assertThat(article.get("scheduledRevisionId")).isNull();
            assertThat(article.get("publishedRevisionId")).isEqualTo(fixture.revisionId());
            assertThat(article.get("title")).isEqualTo("Scheduled editorial headline");
            assertThat(((Number) article.get("aggregateVersion")).longValue()).isEqualTo(2);
        });
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "ScheduledPublicationJob" WHERE "id" = ?
                """, String.class, jobId)).isEqualTo("PUBLISHED");
        assertThat(count("EditorialAuditEvent", "articleId", fixture.articleId())).isEqualTo(1);
        assertThat(count("TransactionalOutbox", "aggregateId", fixture.articleId())).isEqualTo(1);
    }

    @Test
    void scheduledRevisionWithoutCurrentHumanApprovalMovesToManualReview() {
        Fixture fixture = fixture(false);
        String owner = "scheduler-integration-" + token();
        String jobId = insertLeasedJob(fixture, owner, Instant.now().minusSeconds(30));

        boolean published = scheduler.processLeasedJob(jobId, owner);

        assertThat(published).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "ScheduledPublicationJob" WHERE "id" = ?
                """, String.class, jobId)).isEqualTo("REQUIRES_REVIEW");
        assertThat(jdbc.queryForObject("""
                SELECT "workflowStatus"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject("""
                SELECT "publishedRevisionId" FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isNull();
        assertThat(count("EditorialAuditEvent", "articleId", fixture.articleId())).isZero();
        assertThat(count("TransactionalOutbox", "aggregateId", fixture.articleId())).isZero();
    }

    @Test
    void outboxConsumerAdvancesPublicationEpochExactlyOncePerEvent() {
        String suffix = token();
        String publicationId = "pub_" + suffix;
        jdbc.update("""
                INSERT INTO "Publication" (
                    "id", "slug", "name", "organizationId", "timeZone", "timeZoneConfirmedAt"
                ) VALUES (?, ?, 'Cache epoch test', 'org_legacy_edition', 'UTC', CURRENT_TIMESTAMP)
                """,
                publicationId,
                "cache-" + suffix);

        insertOutboxEvent(publicationId, "article-a", 1);
        outbox.poll();

        assertThat(cacheEpoch(publicationId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "TransactionalOutbox"
                WHERE "aggregateId" = 'article-a'
                """, String.class)).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM "OutboxConsumerReceipt"
                WHERE "consumerName" = 'publication-cache-epoch-v1'
                  AND "eventId" IN (
                    SELECT "id" FROM "TransactionalOutbox" WHERE "aggregateId" = 'article-a'
                  )
                """, Long.class)).isEqualTo(1L);

        outbox.poll();
        assertThat(cacheEpoch(publicationId)).isEqualTo(1);

        insertOutboxEvent(publicationId, "article-b", 2);
        outbox.poll();
        assertThat(cacheEpoch(publicationId)).isEqualTo(2);
    }

    private Fixture fixture(boolean withHumanApproval) {
        String suffix = token();
        String userId = "usr_" + suffix;
        String publicationId = "pub_" + suffix;
        String authorId = "aut_" + suffix;
        String articleId = "art_" + suffix;
        String revisionId = "rev_" + suffix;

        jdbc.update("""
                INSERT INTO "User" ("id", "email", "name", "role", "passwordHash")
                VALUES (?, ?, 'Scheduler Reviewer', 'EDITOR', 'scrypt$fixture')
                """,
                userId,
                suffix + "@scheduler.example");
        jdbc.update("""
                INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                VALUES (?, ?, 'Scheduled Author', 'Contributor', 'Bio', '')
                """,
                authorId,
                "author-" + suffix);
        jdbc.update("""
                INSERT INTO "Publication" (
                    "id", "slug", "name", "organizationId", "timeZone", "timeZoneConfirmedAt"
                ) VALUES (?, ?, 'Scheduled publication', 'org_legacy_edition',
                          'Europe/London', CURRENT_TIMESTAMP)
                """,
                publicationId,
                "scheduled-" + suffix);

        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "scheduledAt", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "scheduledRevisionId",
                    "workflowStatus"
                ) VALUES (
                    ?, ?, 'Legacy projection headline', 'Scheduled deck', 'Culture',
                    ARRAY['Culture'], '[]'::jsonb,
                    'https://images.example.test/scheduled.jpg',
                    'A clear scheduled hero image', 'Photographer / EDITION', 5, false,
                    'DRAFT', 'A scheduled article body.',
                    TIMESTAMP '2026-12-31 12:30:00', NULL,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, ?, 1, ?, NULL, ?, ?,
                    'SCHEDULED'
                )
                """,
                articleId,
                "story-" + suffix,
                publicationId,
                authorId,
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
                ) VALUES (
                    ?, ?, 1, ?, 'Scheduled editorial headline', 'Scheduled deck', 'Culture',
                    ARRAY['Culture'], 'The immutable approved content.',
                    'https://images.example.test/scheduled.jpg',
                    'A clear scheduled hero image', 'Photographer / EDITION', '[]'::jsonb,
                    5, false, '{}'::jsonb, 1, ?, ?, 'Scheduled Author', ?, 'Contributor',
                    'Bio', '', ?, 'Scheduler fixture'
                )
                """,
                revisionId,
                articleId,
                "story-" + suffix,
                "d".repeat(64),
                authorId,
                "author-" + suffix,
                userId);

        if (withHumanApproval) {
            jdbc.update("""
                    INSERT INTO "ArticleRevisionApproval" (
                        "id", "articleId", "revisionId", "decision", "source",
                        "reviewerUserId", "note", "policyVersion", "decidedAt"
                    ) VALUES (?, ?, ?, 'APPROVED', 'HUMAN', ?,
                              'Approved for scheduled publication', 'scheduler-test-v1', CURRENT_TIMESTAMP)
                    """,
                    "approval_" + suffix,
                    articleId,
                    revisionId,
                    userId);
        }

        return new Fixture(publicationId, articleId, revisionId);
    }

    private String insertLeasedJob(Fixture fixture, String owner, Instant scheduledAt) {
        String jobId = "job_" + token();
        jdbc.update("""
                INSERT INTO "ScheduledPublicationJob" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "scheduledAt", "publicationTimeZone", "status", "idempotencyKey",
                    "attemptCount", "maxAttempts", "nextAttemptAt", "leaseOwner", "leaseExpiresAt"
                ) VALUES (
                    ?, 'org_legacy_edition', ?, ?, ?, ?, 'Europe/London', 'LEASED', ?,
                    0, 8, ?, ?, ?
                )
                """,
                jobId,
                fixture.publicationId(),
                fixture.articleId(),
                fixture.revisionId(),
                Timestamp.from(scheduledAt),
                "schedule-key-" + token(),
                Timestamp.from(scheduledAt),
                owner,
                Timestamp.from(Instant.now().plusSeconds(120)));
        return jobId;
    }

    private void insertOutboxEvent(String publicationId, String articleId, long version) {
        String eventType = "article.revision-created";
        String eventId = "outbox_" + token();
        String eventKey = articleId + ":" + version + ":" + eventType;
        String payload = """
                {"publicationId":"%s","articleId":"%s","aggregateVersion":%d}
                """.formatted(publicationId, articleId, version).trim();
        jdbc.update("""
                INSERT INTO "TransactionalOutbox" (
                    "id", "eventKey", "aggregateType", "aggregateId",
                    "aggregateVersion", "eventType", "schemaVersion",
                    "payload", "status", "availableAt", "createdAt", "updatedAt"
                ) VALUES (?, ?, 'Article', ?, ?, ?, 1, ?::jsonb,
                          'PENDING', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                eventId,
                eventKey,
                articleId,
                version,
                eventType,
                payload);
    }

    private long cacheEpoch(String publicationId) {
        return jdbc.queryForObject("""
                SELECT "epoch" FROM "PublicationCacheEpoch" WHERE "publicationId" = ?
                """,
                Long.class,
                publicationId);
    }

    private long count(String table, String column, String id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE \"" + column + "\" = ?",
                Long.class,
                id);
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Fixture(
            String publicationId,
            String articleId,
            String revisionId) {
    }
}
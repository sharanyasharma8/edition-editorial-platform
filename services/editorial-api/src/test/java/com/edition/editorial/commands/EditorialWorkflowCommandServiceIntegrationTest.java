package com.edition.editorial.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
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
import com.edition.editorial.workflow.EditorialAction;
import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
@Transactional
class EditorialWorkflowCommandServiceIntegrationTest {

    @Autowired
    private EditorialWorkflowCommandService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void editorApprovalIsPersistedWithAuditOutboxAndVersionInOneTransaction() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);
        WorkflowCommandResult result = execute(
                fixture, EditorialAction.APPROVE_REVISION, "approval-1", null, null);

        assertThat(result.status()).isEqualTo(ArticleStatus.REVIEW);
        assertThat(result.approvedRevisionId()).isEqualTo(fixture.revisionId());
        assertThat(result.aggregateVersion()).isEqualTo(2);
        assertThat(count("ArticleRevisionApproval", "articleId", fixture.articleId())).isEqualTo(1);
        assertThat(count("EditorialAuditEvent", "articleId", fixture.articleId())).isEqualTo(1);
        assertThat(count("TransactionalOutbox", "aggregateId", fixture.articleId())).isEqualTo(1);

        Map<String, Object> article = jdbc.queryForMap("""
                SELECT "workflowStatus"::text AS "workflowStatus",
                       "status"::text AS "status",
                       "approvedRevisionId", "publishedRevisionId", "aggregateVersion"
                FROM "Article" WHERE "id" = ?
                """, fixture.articleId());
        assertThat(article.get("workflowStatus")).isEqualTo("REVIEW");
        assertThat(article.get("status")).isEqualTo("DRAFT");
        assertThat(article.get("approvedRevisionId")).isEqualTo(fixture.revisionId());
        assertThat(article.get("publishedRevisionId")).isNull();
        assertThat(((Number) article.get("aggregateVersion")).longValue()).isEqualTo(2);
    }

    @Test
    void authorCanSubmitOnlyAnAssignedDraftForReview() {
        Fixture fixture = fixture("AUTHOR", "DRAFT", false);
        WorkflowCommandResult result = execute(
                fixture, EditorialAction.SUBMIT_FOR_REVIEW, "submit-1", null, null);

        assertThat(result.status()).isEqualTo(ArticleStatus.REVIEW);
        assertThat(result.aggregateVersion()).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT "workflowStatus"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("REVIEW");
        assertThat(count("EditorialAuditEvent", "articleId", fixture.articleId())).isEqualTo(1);
    }

    @Test
    void authorWithoutExplicitAssignmentCannotSubmitForReview() {
        Fixture fixture = fixture("AUTHOR", "DRAFT", false);
        jdbc.update("""
                DELETE FROM "ArticleContributorAssignment"
                WHERE "articleId" = ?
                """, fixture.articleId());

        assertViolation(
                () -> execute(fixture, EditorialAction.SUBMIT_FOR_REVIEW, "unassigned", null, null),
                WorkflowErrorCode.OWNERSHIP_REQUIRED);
        assertThat(jdbc.queryForObject("""
                SELECT "workflowStatus"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("DRAFT");
    }

    @Test
    void editorCanPublishOnlyTheCurrentlyApprovedRevision() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);
        approveCurrentRevision(fixture);

        WorkflowCommandResult result = execute(
                fixture, EditorialAction.PUBLISH_NOW, "publish-1", null, null);

        assertThat(result.status()).isEqualTo(ArticleStatus.PUBLISHED);
        assertThat(result.publishedRevisionId()).isEqualTo(fixture.revisionId());
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("""
                SELECT "publishedRevisionId" FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo(fixture.revisionId());
        assertThat(jdbc.queryForObject("""
                SELECT "title" FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("Editorial headline");
    }

    @Test
    void publishingCannotRelyOnAnApprovalPointerWithoutHumanApprovalEvidence() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);
        jdbc.update("""
                UPDATE "Article" SET "approvedRevisionId" = ? WHERE "id" = ?
                """, fixture.revisionId(), fixture.articleId());

        assertViolation(
                () -> execute(fixture, EditorialAction.PUBLISH_NOW, "publish-no-evidence", null, null),
                WorkflowErrorCode.REVISION_NOT_APPROVED);
    }

    @Test
    void schedulingCreatesDurableJobForExactApprovedRevision() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);
        approveCurrentRevision(fixture);
        Instant scheduledAt = Instant.now().plusSeconds(86_400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        WorkflowCommandResult result = execute(
                fixture, EditorialAction.SCHEDULE, "schedule-1", scheduledAt, null);

        assertThat(result.status()).isEqualTo(ArticleStatus.SCHEDULED);
        assertThat(result.scheduledRevisionId()).isEqualTo(fixture.revisionId());
        Map<String, Object> job = jdbc.queryForMap("""
                SELECT "status"::text AS "status", "revisionId",
                       "publicationTimeZone", "scheduledAt"
                FROM "ScheduledPublicationJob" WHERE "articleId" = ?
                """, fixture.articleId());
        assertThat(job.get("status")).isEqualTo("READY");
        assertThat(job.get("revisionId")).isEqualTo(fixture.revisionId());
        assertThat(job.get("publicationTimeZone")).isEqualTo("Europe/London");
        assertThat(((Timestamp) job.get("scheduledAt")).toInstant()).isEqualTo(scheduledAt);
    }

    @Test
    void cancellingScheduleCancelsTheDurableJobAndClearsTheScheduledPointer() {
        Fixture fixture = fixture("EDITOR", "SCHEDULED", false);
        insertScheduledJob(fixture, Instant.now().plusSeconds(86_400));

        WorkflowCommandResult result = execute(
                fixture, EditorialAction.CANCEL_SCHEDULE, "cancel-1", null, null);

        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(result.scheduledRevisionId()).isNull();
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "ScheduledPublicationJob" WHERE "articleId" = ?
                """, String.class, fixture.articleId())).isEqualTo("CANCELLED");
    }

    @Test
    void unpublishClearsOnlyThePublicPointerAndPreservesRevisionHistory() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);

        WorkflowCommandResult result = execute(
                fixture, EditorialAction.UNPUBLISH, "unpublish-1", null, null);

        assertThat(result.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(result.publishedRevisionId()).isNull();
        assertThat(count("ArticleRevision", "articleId", fixture.articleId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("DRAFT");
    }

    @Test
    void archiveAndRestoreNeverRepublishAnArchivedRevision() {
        Fixture fixture = fixture("EDITOR", "PUBLISHED", true);
        WorkflowCommandResult archived = execute(
                fixture, EditorialAction.ARCHIVE, "archive-1", null, null);

        assertThat(archived.status()).isEqualTo(ArticleStatus.ARCHIVED);
        assertThat(archived.publishedRevisionId()).isNull();

        WorkflowCommandResult restored = execute(
                new Fixture(fixture.userId(), fixture.publicationId(), fixture.articleId(),
                        fixture.authorId(), fixture.revisionId(), 2),
                EditorialAction.RESTORE, "restore-1", null, null);

        assertThat(restored.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(restored.approvedRevisionId()).isNull();
        assertThat(restored.publishedRevisionId()).isNull();
        assertThat(jdbc.queryForObject("""
                SELECT "status"::text FROM "Article" WHERE "id" = ?
                """, String.class, fixture.articleId())).isEqualTo("DRAFT");
    }

    @Test
    void idempotentRetryReturnsPriorResultWithoutDuplicatingApprovalOrEvents() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);
        WorkflowCommandResult first = execute(
                fixture, EditorialAction.APPROVE_REVISION, "same-approval-key", null, null);
        WorkflowCommandResult replay = execute(
                new Fixture(fixture.userId(), fixture.publicationId(), fixture.articleId(),
                        fixture.authorId(), fixture.revisionId(), 1),
                EditorialAction.APPROVE_REVISION, "same-approval-key", null, null);

        assertThat(first.aggregateVersion()).isEqualTo(2);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.aggregateVersion()).isEqualTo(2);
        assertThat(count("ArticleRevisionApproval", "articleId", fixture.articleId())).isEqualTo(1);
        assertThat(count("EditorialAuditEvent", "articleId", fixture.articleId())).isEqualTo(1);
        assertThat(count("TransactionalOutbox", "aggregateId", fixture.articleId())).isEqualTo(1);
    }

    @Test
    void sameIdempotencyKeyCannotBeReusedForDifferentWorkflowAction() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);
        execute(fixture, EditorialAction.APPROVE_REVISION, "reuse-key", null, null);

        assertViolation(
                () -> execute(
                        new Fixture(fixture.userId(), fixture.publicationId(), fixture.articleId(),
                                fixture.authorId(), fixture.revisionId(), 1),
                        EditorialAction.REJECT_REVISION, "reuse-key", null, "Not approved"),
                WorkflowErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void staleAggregateVersionCannotChangeWorkflowOrCreateEvents() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);

        assertViolation(
                () -> execute(
                        new Fixture(fixture.userId(), fixture.publicationId(), fixture.articleId(),
                                fixture.authorId(), fixture.revisionId(), 2),
                        EditorialAction.APPROVE_REVISION, "stale-approval", null, null),
                WorkflowErrorCode.CONCURRENT_MODIFICATION);

        assertThat(jdbc.queryForObject("""
                SELECT "aggregateVersion" FROM "Article" WHERE "id" = ?
                """, Long.class, fixture.articleId())).isEqualTo(1L);
        assertThat(count("EditorialAuditEvent", "articleId", fixture.articleId())).isZero();
    }

    @Test
    void workflowCommandCannotBeUsedAcrossPublications() {
        Fixture fixture = fixture("EDITOR", "REVIEW", false);

        assertViolation(
                () -> service.execute(
                        new VerifiedEditorialActor(fixture.userId()),
                        "another-publication",
                        fixture.articleId(),
                        new EditorialWorkflowCommand(
                                fixture.revisionId(), 1, "cross-publication",
                                EditorialAction.APPROVE_REVISION, null, null)),
                WorkflowErrorCode.ARTICLE_NOT_FOUND);
    }

    private WorkflowCommandResult execute(
            Fixture fixture,
            EditorialAction action,
            String key,
            Instant scheduledAt,
            String note) {
        return service.execute(
                new VerifiedEditorialActor(fixture.userId()),
                fixture.publicationId(),
                fixture.articleId(),
                new EditorialWorkflowCommand(
                        fixture.revisionId(),
                        fixture.aggregateVersion(),
                        key,
                        action,
                        scheduledAt,
                        note));
    }

    private void approveCurrentRevision(Fixture fixture) {
        jdbc.update("""
                UPDATE "Article"
                SET "approvedRevisionId" = ?
                WHERE "id" = ?
                """, fixture.revisionId(), fixture.articleId());
        jdbc.update("""
                INSERT INTO "ArticleRevisionApproval" (
                    "id", "articleId", "revisionId", "decision", "source",
                    "reviewerUserId", "note", "policyVersion", "decidedAt"
                )
                VALUES (?, ?, ?, 'APPROVED', 'HUMAN', ?, 'Test approval evidence',
                        'integration-test-v1', CURRENT_TIMESTAMP)
                """,
                "approval_" + token(),
                fixture.articleId(),
                fixture.revisionId(),
                fixture.userId());
    }

    private void insertScheduledJob(Fixture fixture, Instant scheduledAt) {
        jdbc.update("""
                UPDATE "Article"
                SET "scheduledRevisionId" = ?, "approvedRevisionId" = ?
                WHERE "id" = ?
                """, fixture.revisionId(), fixture.revisionId(), fixture.articleId());
        jdbc.update("""
                INSERT INTO "ScheduledPublicationJob" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "scheduledAt", "publicationTimeZone", "status", "idempotencyKey",
                    "attemptCount", "maxAttempts", "nextAttemptAt"
                )
                VALUES (?, 'org_legacy_edition', ?, ?, ?, ?, 'Europe/London',
                        'READY', ?, 0, 8, ?)
                """,
                "job_" + token(),
                fixture.publicationId(),
                fixture.articleId(),
                fixture.revisionId(),
                Timestamp.from(scheduledAt),
                "job-key-" + token(),
                Timestamp.from(scheduledAt));
    }

    private Fixture fixture(String role, String workflowStatus, boolean published) {
        String suffix = token();
        String userId = "usr_" + suffix;
        String publicationId = "pub_" + suffix;
        String authorId = "aut_" + suffix;
        String articleId = "art_" + suffix;
        String revisionId = "rev_" + suffix;

        jdbc.update("""
                INSERT INTO "User" ("id", "email", "name", "role", "passwordHash")
                VALUES (?, ?, 'Workflow Integration User', ?::"UserRole", 'scrypt$fixture')
                """, userId, suffix + "@workflow.example", role);
        jdbc.update("""
                INSERT INTO "OrganizationMembership" (
                    "id", "organizationId", "userId", "role", "status"
                ) VALUES (?, 'org_legacy_edition', ?, 'MEMBER', 'ACTIVE')
                """, "orgmem_" + suffix, userId);
        jdbc.update("""
                INSERT INTO "Publication" (
                    "id", "slug", "name", "organizationId", "timeZone", "timeZoneConfirmedAt"
                ) VALUES (?, ?, 'Workflow test publication', 'org_legacy_edition',
                          'Europe/London', CURRENT_TIMESTAMP)
                """, publicationId, "workflow-" + suffix);
        jdbc.update("""
                INSERT INTO "PublicationMembership" (
                    "id", "organizationId", "publicationId", "userId", "role", "status"
                ) VALUES (?, 'org_legacy_edition', ?, ?, ?::"PublicationRole", 'ACTIVE')
                """, "mem_" + suffix, publicationId, userId, role);
        jdbc.update("""
                INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                VALUES (?, ?, 'Workflow Author', 'Contributor', 'Bio', '')
                """, authorId, "author-" + suffix);

        String legacyStatus = published ? "PUBLISHED" : "DRAFT";
        jdbc.update("""
                INSERT INTO "Article" (
                    "id", "slug", "title", "dek", "category", "tags", "galleryImages",
                    "heroImage", "heroAlt", "imageCredit", "readMinutes", "featured",
                    "status", "body", "publishedAt", "createdAt", "updatedAt",
                    "publicationId", "authorId", "aggregateVersion", "currentRevisionId",
                    "publishedRevisionId", "approvedRevisionId", "scheduledRevisionId",
                    "workflowStatus"
                ) VALUES (
                    ?, ?, 'Editorial headline', 'Editorial deck', 'Culture', ARRAY['Culture'],
                    '[]'::jsonb, 'https://images.example.test/hero.jpg',
                    'A considered editorial hero image', 'Editorial photographer', 5, false,
                    ?::"ArticleStatus", 'Editorial body copy.', ?,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, ?, 1, ?, ?, ?, NULL,
                    ?::"ArticleStatus"
                )
                """,
                articleId,
                "story-" + suffix,
                legacyStatus,
                published ? Timestamp.from(Instant.now()) : null,
                publicationId,
                authorId,
                revisionId,
                published ? revisionId : null,
                published ? revisionId : null,
                workflowStatus);
        jdbc.update("""
                INSERT INTO "ArticleRevision" (
                    "id", "articleId", "revisionNumber", "slug", "title", "dek", "category",
                    "tags", "body", "heroImage", "heroAlt", "imageCredit", "galleryImages",
                    "readMinutes", "featured", "seoMetadata", "contentFormatVersion",
                    "contentHash", "authorId", "authorName", "authorSlug", "authorRole",
                    "authorBio", "authorAvatar", "createdByUserId", "createdByLabel"
                ) VALUES (
                    ?, ?, 1, ?, 'Editorial headline', 'Editorial deck', 'Culture',
                    ARRAY['Culture'], 'Editorial body copy.', 'https://images.example.test/hero.jpg',
                    'A considered editorial hero image', 'Editorial photographer', '[]'::jsonb,
                    5, false, '{}'::jsonb, 1, ?, ?, 'Workflow Author', ?, 'Contributor',
                    'Bio', '', ?, 'Workflow integration fixture'
                )
                """,
                revisionId,
                articleId,
                "story-" + suffix,
                "c".repeat(64),
                authorId,
                "author-" + suffix,
                userId);

        if ("AUTHOR".equals(role)) {
            jdbc.update("""
                    INSERT INTO "ArticleContributorAssignment" (
                        "id", "organizationId", "publicationId", "articleId",
                        "userId", "role", "assignedByUserId"
                    ) VALUES (?, 'org_legacy_edition', ?, ?, ?, 'PRIMARY_AUTHOR', ?)
                    """,
                    "assignment_" + suffix,
                    publicationId,
                    articleId,
                    userId,
                    userId);
        }

        return new Fixture(userId, publicationId, articleId, authorId, revisionId, 1);
    }

    private long count(String table, String column, String articleId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE \"" + column + "\" = ?",
                Long.class,
                articleId);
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

    private record Fixture(
            String userId,
            String publicationId,
            String articleId,
            String authorId,
            String revisionId,
            long aggregateVersion) {
    }
}
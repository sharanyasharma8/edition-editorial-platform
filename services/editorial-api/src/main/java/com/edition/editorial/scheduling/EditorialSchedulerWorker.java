package com.edition.editorial.scheduling;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import com.edition.editorial.workflow.ArticleStatus;
import com.edition.editorial.workflow.ArticleWorkflowPolicy;
import com.edition.editorial.workflow.EditorialAction;
import com.edition.editorial.workflow.WorkflowContext;
import com.edition.editorial.workflow.WorkflowDecision;
import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

/**
 * PostgreSQL-backed scheduled-publication worker.
 *
 * Claims due jobs with SKIP LOCKED, then locks rows in the same order as
 * editorial commands (publication, article, job). A job can publish only the
 * exact current revision that still has a current human approval decision.
 * A crash leaves a lease that another worker may recover after expiry.
 */
@Component
@ConditionalOnProperty(name = "edition.workers.enabled", havingValue = "true")
public class EditorialSchedulerWorker {

    private static final int BATCH_SIZE = 20;
    private static final int LEASE_SECONDS = 90;

    private final JdbcTemplate jdbc;
    private final ArticleWorkflowPolicy workflowPolicy;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;

    public EditorialSchedulerWorker(
            JdbcTemplate jdbc,
            ArticleWorkflowPolicy workflowPolicy,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.workflowPolicy = workflowPolicy;
        this.objectMapper = objectMapper;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "\${edition.scheduler.poll-delay-ms:5000}")
    public void poll() {
        String owner = "scheduler-" + UUID.randomUUID().toString().replace("-", "");
        List<String> jobIds = transactions.execute(status -> claimBatch(owner));
        if (jobIds == null || jobIds.isEmpty()) return;

        for (String jobId : jobIds) {
            try {
                processLeasedJob(jobId, owner);
            } catch (RuntimeException exception) {
                transactions.execute(status -> {
                    recordFailure(jobId, owner, exception);
                    return Boolean.TRUE;
                });
            }
        }
    }

    private List<String> claimBatch(String owner) {
        List<String> ids = jdbc.query("""
                SELECT "id"
                FROM "ScheduledPublicationJob"
                WHERE (
                    "status" IN ('READY', 'RETRY')
                    AND "scheduledAt" <= CURRENT_TIMESTAMP
                    AND "nextAttemptAt" <= CURRENT_TIMESTAMP
                ) OR (
                    "status" = 'LEASED'
                    AND "leaseExpiresAt" <= CURRENT_TIMESTAMP
                )
                ORDER BY "scheduledAt", "createdAt"
                FOR UPDATE SKIP LOCKED
                LIMIT ?
                """,
                (rs, rowNum) -> rs.getString("id"),
                BATCH_SIZE);

        for (String id : ids) {
            jdbc.update("""
                    UPDATE "ScheduledPublicationJob"
                    SET "status" = 'LEASED',
                        "leaseOwner" = ?,
                        "leaseExpiresAt" = CURRENT_TIMESTAMP + (? * INTERVAL '1 second'),
                        "updatedAt" = CURRENT_TIMESTAMP
                    WHERE "id" = ?
                    """,
                    owner,
                    LEASE_SECONDS,
                    id);
        }
        return ids;
    }

    /**
     * Exposed for focused PostgreSQL integration tests. Production callers use
     * the scheduler poller; callers cannot choose the worker owner without
     * possessing the private Java process boundary.
     */
    public boolean processLeasedJob(String jobId, String owner) {
        Boolean processed = transactions.execute(status -> publishLeasedJob(jobId, owner));
        return Boolean.TRUE.equals(processed);
    }

    private boolean publishLeasedJob(String jobId, String owner) {
        Map<String, Object> jobReference;
        try {
            jobReference = jdbc.queryForMap("""
                    SELECT "organizationId", "publicationId", "articleId", "revisionId"
                    FROM "ScheduledPublicationJob"
                    WHERE "id" = ?
                    """,
                    jobId);
        } catch (EmptyResultDataAccessException exception) {
            return false;
        }

        String organizationId = (String) jobReference.get("organizationId");
        String publicationId = (String) jobReference.get("publicationId");
        String articleId = (String) jobReference.get("articleId");
        String revisionId = (String) jobReference.get("revisionId");

        Publication publication = loadPublicationForUpdate(publicationId);
        Article article = loadArticleForUpdate(organizationId, publicationId, articleId);
        LockedJob job = loadJobForUpdate(jobId);

        Instant now = Instant.now();
        if (!"LEASED".equals(job.status())
                || !owner.equals(job.leaseOwner())
                || job.leaseExpiresAt() == null
                || !job.leaseExpiresAt().isAfter(now)) {
            return false;
        }

        if (!revisionId.equals(job.revisionId())) {
            moveToReview(jobId, owner, "The scheduled job revision changed while it was leased.");
            return false;
        }

        try {
            requireHumanApproval(articleId, revisionId);
            WorkflowContext context = new WorkflowContext(
                    article.workflowStatus(),
                    article.currentRevisionId(),
                    article.approvedRevisionId(),
                    article.scheduledRevisionId(),
                    article.publishedRevisionId(),
                    revisionId,
                    false,
                    false,
                    null,
                    true,
                    publication.timeZone(),
                    publication.timeZoneConfirmedAt() != null,
                    job.scheduledAt(),
                    now);
            WorkflowDecision decision = workflowPolicy.decide(context, EditorialAction.PUBLISH_SCHEDULED);

            if (decision.status() != ArticleStatus.PUBLISHED
                    || !revisionId.equals(decision.publishedRevisionId())) {
                throw new WorkflowRuleViolation(
                        WorkflowErrorCode.DATABASE_INVARIANT,
                        "The scheduler policy did not produce the expected published revision.");
            }

            long nextVersion = article.aggregateVersion() + 1;
            int updated = jdbc.update("""
                    UPDATE "Article"
                    SET "status" = 'PUBLISHED',
                        "workflowStatus" = 'PUBLISHED',
                        "publishedRevisionId" = ?,
                        "scheduledRevisionId" = NULL,
                        "scheduledAt" = NULL,
                        "publishedAt" = ?,
                        "aggregateVersion" = "aggregateVersion" + 1,
                        "updatedAt" = CURRENT_TIMESTAMP
                    WHERE "id" = ?
                      AND "publicationId" = ?
                      AND "aggregateVersion" = ?
                      AND "currentRevisionId" = ?
                      AND "approvedRevisionId" = ?
                      AND "scheduledRevisionId" = ?
                      AND "workflowStatus" = 'SCHEDULED'
                    """,
                    revisionId,
                    Timestamp.from(now),
                    articleId,
                    publicationId,
                    article.aggregateVersion(),
                    revisionId,
                    revisionId,
                    revisionId);
            if (updated != 1) {
                throw new WorkflowRuleViolation(
                        WorkflowErrorCode.CONCURRENT_MODIFICATION,
                        "The scheduled article changed before publication.");
            }

            copyRevisionToReaderProjection(articleId, revisionId);

            int jobUpdated = jdbc.update("""
                    UPDATE "ScheduledPublicationJob"
                    SET "status" = 'PUBLISHED',
                        "leaseOwner" = NULL,
                        "leaseExpiresAt" = NULL,
                        "publishedAt" = ?,
                        "lastError" = NULL,
                        "updatedAt" = CURRENT_TIMESTAMP
                    WHERE "id" = ?
                      AND "status" = 'LEASED'
                      AND "leaseOwner" = ?
                    """,
                    Timestamp.from(now),
                    jobId,
                    owner);
            if (jobUpdated != 1) {
                throw new WorkflowRuleViolation(
                        WorkflowErrorCode.DATABASE_INVARIANT,
                        "The scheduled job lease was lost before acknowledgement.");
            }

            appendAuditEvent(publication, article, revisionId, nextVersion, now);
            appendOutboxEvent(publication, article, revisionId, nextVersion, now);
            return true;
        } catch (WorkflowRuleViolation exception) {
            moveToReview(jobId, owner, exception.getMessage());
            return false;
        }
    }

    private Publication loadPublicationForUpdate(String publicationId) {
        return jdbc.queryForObject("""
                SELECT "organizationId", "timeZone", "timeZoneConfirmedAt"
                FROM "Publication"
                WHERE "id" = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> new Publication(
                        rs.getString("organizationId"),
                        rs.getString("timeZone"),
                        rs.getTimestamp("timeZoneConfirmedAt") == null
                                ? null : rs.getTimestamp("timeZoneConfirmedAt").toInstant()),
                publicationId);
    }

    private Article loadArticleForUpdate(
            String organizationId,
            String publicationId,
            String articleId) {
        return jdbc.queryForObject("""
                SELECT a."id", a."publicationId",
                       a."workflowStatus"::text AS "workflowStatus",
                       a."aggregateVersion", a."currentRevisionId",
                       a."approvedRevisionId", a."scheduledRevisionId",
                       a."publishedRevisionId"
                FROM "Article" a
                JOIN "Publication" p ON p."id" = a."publicationId"
                WHERE a."id" = ?
                  AND a."publicationId" = ?
                  AND p."organizationId" = ?
                FOR UPDATE OF a
                """,
                (rs, rowNum) -> new Article(
                        rs.getString("id"),
                        rs.getString("publicationId"),
                        ArticleStatus.valueOf(rs.getString("workflowStatus")),
                        rs.getLong("aggregateVersion"),
                        rs.getString("currentRevisionId"),
                        rs.getString("approvedRevisionId"),
                        rs.getString("scheduledRevisionId"),
                        rs.getString("publishedRevisionId")),
                articleId,
                publicationId,
                organizationId);
    }

    private LockedJob loadJobForUpdate(String jobId) {
        return jdbc.queryForObject("""
                SELECT "status"::text AS "status", "leaseOwner",
                       "leaseExpiresAt", "scheduledAt", "revisionId"
                FROM "ScheduledPublicationJob"
                WHERE "id" = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> new LockedJob(
                        rs.getString("status"),
                        rs.getString("leaseOwner"),
                        rs.getTimestamp("leaseExpiresAt") == null
                                ? null : rs.getTimestamp("leaseExpiresAt").toInstant(),
                        rs.getTimestamp("scheduledAt").toInstant(),
                        rs.getString("revisionId")),
                jobId);
    }

    private void requireHumanApproval(String articleId, String revisionId) {
        String decision = jdbc.query("""
                SELECT "decision"::text
                FROM "ArticleRevisionApproval"
                WHERE "articleId" = ? AND "revisionId" = ?
                ORDER BY "decidedAt" DESC, "id" DESC
                LIMIT 1
                """,
                rs -> rs.next() ? rs.getString(1) : null,
                articleId,
                revisionId);
        if (!"APPROVED".equals(decision)) {
            throw new WorkflowRuleViolation(
                    WorkflowErrorCode.REVISION_NOT_APPROVED,
                    "The scheduled revision no longer has a current human approval.");
        }
    }

    private void copyRevisionToReaderProjection(String articleId, String revisionId) {
        int copied = jdbc.update("""
                UPDATE "Article" a
                SET "slug" = r."slug",
                    "title" = r."title",
                    "dek" = r."dek",
                    "category" = r."category",
                    "tags" = r."tags",
                    "galleryImages" = r."galleryImages",
                    "heroImage" = r."heroImage",
                    "heroAlt" = r."heroAlt",
                    "imageCredit" = r."imageCredit",
                    "readMinutes" = r."readMinutes",
                    "featured" = r."featured",
                    "body" = r."body"
                FROM "ArticleRevision" r
                WHERE a."id" = ?
                  AND r."articleId" = a."id"
                  AND r."id" = ?
                """,
                articleId,
                revisionId);
        if (copied != 1) {
            throw new WorkflowRuleViolation(
                    WorkflowErrorCode.DATABASE_INVARIANT,
                    "The scheduled revision could not be projected to the reader record.");
        }
    }

    private void appendAuditEvent(
            Publication publication,
            Article article,
            String revisionId,
            long aggregateVersion,
            Instant occurredAt) {
        String payload = writeJson(Map.of(
                "workflowStatus", ArticleStatus.PUBLISHED.name(),
                "revisionId", revisionId,
                "aggregateVersion", aggregateVersion,
                "publicationTimeZone", publication.timeZone(),
                "scheduledPublicationCompleted", true));
        jdbc.update("""
                INSERT INTO "EditorialAuditEvent" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "actorUserId", "actorLabel", "eventType", "schemaVersion",
                    "payload", "occurredAt"
                )
                VALUES (?, ?, ?, ?, ?, NULL, 'scheduled-publisher',
                        'article.scheduled-publication-completed', 1, ?::jsonb, ?)
                """,
                "audit_" + token(),
                publication.organizationId(),
                article.publicationId(),
                article.id(),
                revisionId,
                payload,
                Timestamp.from(occurredAt));
    }

    private void appendOutboxEvent(
            Publication publication,
            Article article,
            String revisionId,
            long aggregateVersion,
            Instant occurredAt) {
        String eventType = "article.scheduled-publication-completed";
        String eventKey = article.id() + ":" + aggregateVersion + ":" + eventType;
        String payload = writeJson(Map.of(
                "organizationId", publication.organizationId(),
                "publicationId", article.publicationId(),
                "articleId", article.id(),
                "revisionId", revisionId,
                "aggregateVersion", aggregateVersion,
                "eventType", eventType));
        jdbc.update("""
                INSERT INTO "TransactionalOutbox" (
                    "id", "eventKey", "aggregateType", "aggregateId",
                    "aggregateVersion", "eventType", "schemaVersion",
                    "payload", "status", "availableAt", "createdAt", "updatedAt"
                )
                VALUES (?, ?, 'Article', ?, ?, ?, 1, ?::jsonb,
                        'PENDING', ?, ?, ?)
                """,
                "outbox_" + token(),
                eventKey,
                article.id(),
                aggregateVersion,
                eventType,
                payload,
                Timestamp.from(occurredAt),
                Timestamp.from(occurredAt),
                Timestamp.from(occurredAt));
    }

    private void moveToReview(String jobId, String owner, String reason) {
        String message = reason == null ? "Manual review required." : reason;
        if (message.length() > 1000) message = message.substring(0, 1000);
        jdbc.update("""
                UPDATE "ScheduledPublicationJob"
                SET "status" = 'REQUIRES_REVIEW',
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "lastError" = ?,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "id" = ?
                  AND "status" = 'LEASED'
                  AND "leaseOwner" = ?
                """,
                message,
                jobId,
                owner);
    }

    private void recordFailure(String jobId, String owner, RuntimeException failure) {
        Map<String, Object> row;
        try {
            row = jdbc.queryForMap("""
                    SELECT "attemptCount", "maxAttempts"
                    FROM "ScheduledPublicationJob"
                    WHERE "id" = ? AND "status" = 'LEASED' AND "leaseOwner" = ?
                    FOR UPDATE
                    """,
                    jobId,
                    owner);
        } catch (EmptyResultDataAccessException ignored) {
            return;
        }

        int attempts = ((Number) row.get("attemptCount")).intValue() + 1;
        int maxAttempts = ((Number) row.get("maxAttempts")).intValue();
        boolean deadLetter = attempts >= maxAttempts;
        long delaySeconds = Math.min(3600L, 1L << Math.min(attempts, 11));
        String message = failure.getClass().getSimpleName() + ": "
                + String.valueOf(failure.getMessage());
        if (message.length() > 1000) message = message.substring(0, 1000);

        jdbc.update("""
                UPDATE "ScheduledPublicationJob"
                SET "status" = ?::"ScheduledJobStatus",
                    "attemptCount" = ?,
                    "nextAttemptAt" = ?,
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "lastError" = ?,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "id" = ? AND "leaseOwner" = ?
                """,
                deadLetter ? "DEAD_LETTER" : "RETRY",
                attempts,
                Timestamp.from(Instant.now().plusSeconds(delaySeconds)),
                message,
                jobId,
                owner);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalStateException("The scheduler audit/outbox payload could not be serialized.", exception);
        }
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Publication(
            String organizationId,
            String timeZone,
            Instant timeZoneConfirmedAt) {
    }

    private record Article(
            String id,
            String publicationId,
            ArticleStatus workflowStatus,
            long aggregateVersion,
            String currentRevisionId,
            String approvedRevisionId,
            String scheduledRevisionId,
            String publishedRevisionId) {
    }

    private record LockedJob(
            String status,
            String leaseOwner,
            Instant leaseExpiresAt,
            Instant scheduledAt,
            String revisionId) {
    }
}
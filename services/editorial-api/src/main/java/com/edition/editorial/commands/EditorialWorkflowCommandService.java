package com.edition.editorial.commands;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.edition.editorial.workflow.ArticleStatus;
import com.edition.editorial.workflow.ArticleWorkflowPolicy;
import com.edition.editorial.workflow.EditorialAction;
import com.edition.editorial.workflow.PublicationRole;
import com.edition.editorial.workflow.WorkflowContext;
import com.edition.editorial.workflow.WorkflowDecision;
import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

/**
 * Database-backed editorial state transitions.
 *
 * Every command loads membership and article ownership from PostgreSQL, locks
 * the publication/article aggregate, applies the pure workflow policy, and
 * commits the state change, approval decision, audit event, outbox event and
 * idempotency response in one transaction. This service is intentionally not
 * wired into the active Next.js/Prisma writer before the full migration gates
 * and a single-writer cutover are complete.
 */
@Service
public class EditorialWorkflowCommandService {

    private static final String OPERATION = "article.workflow.transition";
    private static final String POLICY_VERSION = "editorial-workflow-v1";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final ArticleWorkflowPolicy workflowPolicy;

    public EditorialWorkflowCommandService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            ArticleWorkflowPolicy workflowPolicy) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.workflowPolicy = workflowPolicy;
    }

    @Transactional
    public WorkflowCommandResult execute(
            VerifiedEditorialActor actor,
            String publicationId,
            String articleId,
            EditorialWorkflowCommand command) {
        Objects.requireNonNull(actor, "verified actor is required");
        Objects.requireNonNull(command, "workflow command is required");

        requireIdentifier(actor.userId(), "authenticated user ID is required");
        requireIdentifier(publicationId, "publication ID is required");
        requireIdentifier(articleId, "article ID is required");
        requireIdentifier(command.targetRevisionId(), "target revision ID is required");
        requireIdentifier(command.idempotencyKey(), "idempotency key is required");

        if (command.idempotencyKey().length() > 160) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "Idempotency keys must not exceed 160 characters.");
        }
        if (command.expectedAggregateVersion() < 1) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "An expected aggregate version is required.");
        }
        if (command.action() == null) {
            throw violation(WorkflowErrorCode.INVALID_TRANSITION,
                    "A workflow action is required.");
        }
        if (command.action() == EditorialAction.PUBLISH_SCHEDULED) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "Scheduled publication is reserved for the trusted scheduler.");
        }
        if (command.action() == EditorialAction.SCHEDULE && command.scheduledAt() == null) {
            throw violation(WorkflowErrorCode.SCHEDULE_TIME_REQUIRED,
                    "A publication instant is required.");
        }
        if (command.action() != EditorialAction.SCHEDULE && command.scheduledAt() != null) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "A scheduled instant is only valid for the SCHEDULE action.");
        }
        if ((command.action() == EditorialAction.REQUEST_CHANGES
                || command.action() == EditorialAction.REJECT_REVISION)
                && (command.note() == null || command.note().trim().isEmpty())) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "A review note is required for this decision.");
        }
        if (command.note() != null && command.note().length() > 1000) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "Review notes must not exceed 1,000 characters.");
        }

        PublicationRow publication = loadPublicationForUpdate(publicationId);
        Membership membership = loadMembership(actor.userId(), publication, publicationId);
        ArticleRow article = loadArticleForUpdate(publication, publicationId, articleId);
        boolean articleOwner = hasArticleAssignment(actor.userId(), publicationId, articleId);

        // Recheck active membership and author assignment before honoring an
        // idempotent retry. Do not reapply state preconditions to a completed retry.
        requireActorPermission(membership.role(), articleOwner, command.action());
        String requestHash = hashCanonicalRequest(publicationId, articleId, command);
        WorkflowCommandResult replay = findIdempotentReplay(actor, publication, publicationId, requestHash,
                command.idempotencyKey());
        if (replay != null) return replay;

        if (article.aggregateVersion() != command.expectedAggregateVersion()) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "The story changed after it was opened. Reload the latest revision before retrying.");
        }
        if (!Objects.equals(article.currentRevisionId(), command.targetRevisionId())) {
            throw violation(WorkflowErrorCode.REVISION_MISMATCH,
                    "The command must target the exact current immutable revision.");
        }
        ensureRevisionExists(articleId, command.targetRevisionId());
        if (command.action() == EditorialAction.PUBLISH_NOW
                || command.action() == EditorialAction.SCHEDULE) {
            requireCurrentHumanApproval(articleId, command.targetRevisionId());
        }

        Instant now = Instant.now();
        WorkflowContext context = new WorkflowContext(
                article.workflowStatus(),
                article.currentRevisionId(),
                article.approvedRevisionId(),
                article.scheduledRevisionId(),
                article.publishedRevisionId(),
                command.targetRevisionId(),
                true,
                articleOwner,
                membership.role(),
                false,
                publication.timeZone(),
                publication.timeZoneConfirmedAt() != null,
                command.scheduledAt(),
                now);
        WorkflowDecision decision = workflowPolicy.decide(context, command.action());

        String actorLabel = loadActorName(actor.userId());
        String reviewNote = command.note() == null ? "" : command.note().trim();
        appendApprovalDecisionIfRequired(
                actor.userId(), articleId, command.targetRevisionId(), command.action(), reviewNote, now);

        if (decision.scheduledRevisionId() == null && article.scheduledRevisionId() != null) {
            cancelOutstandingSchedule(article);
        }

        long nextVersion = article.aggregateVersion() + 1;
        Timestamp localScheduledAt = decision.status() == ArticleStatus.SCHEDULED
                ? Timestamp.valueOf(LocalDateTime.ofInstant(
                        command.scheduledAt(), ZoneId.of(publication.timeZone())))
                : null;
        Instant publishedAt = command.action() == EditorialAction.PUBLISH_NOW ? now : null;

        int updated = updateArticleState(
                article,
                decision,
                nextVersion,
                localScheduledAt,
                publishedAt,
                decision.publishedRevisionId() == null);
        if (updated != 1) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "The article was changed by another command. Reload before retrying.");
        }

        if (command.action() == EditorialAction.PUBLISH_NOW) {
            copyRevisionToLegacyReaderProjection(articleId, command.targetRevisionId());
        }
        if (command.action() == EditorialAction.SCHEDULE) {
            enqueueScheduledPublication(
                    publication, article, command.targetRevisionId(), command.scheduledAt(),
                    actor.userId(), command.idempotencyKey());
        }

        appendAuditEvent(
                publication,
                articleId,
                command.targetRevisionId(),
                actor.userId(),
                actorLabel,
                decision.eventType(),
                article,
                decision,
                nextVersion,
                reviewNote,
                now);
        appendOutboxEvent(
                publication,
                articleId,
                command.targetRevisionId(),
                decision.eventType(),
                article,
                decision,
                nextVersion,
                now);

        WorkflowCommandResult result = new WorkflowCommandResult(
                articleId,
                decision.status(),
                nextVersion,
                article.currentRevisionId(),
                decision.approvedRevisionId(),
                decision.scheduledRevisionId(),
                decision.publishedRevisionId(),
                decision.eventType(),
                false);
        completeIdempotencyRecord(actor, publication, publicationId, command, requestHash, result);
        return result;
    }

    private PublicationRow loadPublicationForUpdate(String publicationId) {
        try {
            return jdbc.queryForObject("""
                    SELECT "organizationId", "timeZone", "timeZoneConfirmedAt"
                    FROM "Publication"
                    WHERE "id" = ?
                    FOR UPDATE
                    """,
                    (rs, rowNum) -> new PublicationRow(
                            rs.getString("organizationId"),
                            rs.getString("timeZone"),
                            rs.getTimestamp("timeZoneConfirmedAt") == null
                                    ? null : rs.getTimestamp("timeZoneConfirmedAt").toInstant()),
                    publicationId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.ARTICLE_NOT_FOUND,
                    "The requested publication does not exist.");
        }
    }

    private Membership loadMembership(
            String userId,
            PublicationRow publication,
            String publicationId) {
        try {
            return jdbc.queryForObject("""
                    SELECT pm."role"::text AS "role"
                    FROM "PublicationMembership" pm
                    JOIN "OrganizationMembership" om
                      ON om."organizationId" = pm."organizationId"
                     AND om."userId" = pm."userId"
                    WHERE pm."userId" = ?
                      AND pm."organizationId" = ?
                      AND pm."publicationId" = ?
                      AND pm."status" = 'ACTIVE'
                      AND om."status" = 'ACTIVE'
                    FOR SHARE OF pm, om
                    """,
                    (rs, rowNum) -> new Membership(
                            PublicationRole.valueOf(rs.getString("role"))),
                    userId,
                    publication.organizationId(),
                    publicationId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.MEMBERSHIP_REQUIRED,
                    "An active organization and publication membership is required.");
        }
    }

    private ArticleRow loadArticleForUpdate(
            PublicationRow publication,
            String publicationId,
            String articleId) {
        try {
            return jdbc.queryForObject("""
                    SELECT a."id", p."organizationId", a."publicationId", a."authorId",
                           a."workflowStatus"::text AS "workflowStatus",
                           a."aggregateVersion", a."currentRevisionId", a."approvedRevisionId",
                           a."scheduledRevisionId", a."publishedRevisionId"
                    FROM "Article" a
                    JOIN "Publication" p ON p."id" = a."publicationId"
                    WHERE a."id" = ?
                      AND a."publicationId" = ?
                      AND p."organizationId" = ?
                    FOR UPDATE OF a
                    """,
                    (rs, rowNum) -> new ArticleRow(
                            rs.getString("id"),
                            rs.getString("organizationId"),
                            rs.getString("publicationId"),
                            rs.getString("authorId"),
                            ArticleStatus.valueOf(rs.getString("workflowStatus")),
                            rs.getLong("aggregateVersion"),
                            rs.getString("currentRevisionId"),
                            rs.getString("approvedRevisionId"),
                            rs.getString("scheduledRevisionId"),
                            rs.getString("publishedRevisionId")),
                    articleId,
                    publicationId,
                    publication.organizationId());
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.ARTICLE_NOT_FOUND,
                    "The story does not exist in the requested publication.");
        }
    }

    private boolean hasArticleAssignment(String userId, String publicationId, String articleId) {
        return !jdbc.queryForList("""
                SELECT "id"
                FROM "ArticleContributorAssignment"
                WHERE "userId" = ? AND "publicationId" = ? AND "articleId" = ?
                  AND "role" IN ('PRIMARY_AUTHOR', 'CONTRIBUTOR')
                FOR SHARE
                """,
                String.class,
                userId,
                publicationId,
                articleId).isEmpty();
    }

    private void requireActorPermission(
            PublicationRole role,
            boolean articleOwner,
            EditorialAction action) {
        if (role == PublicationRole.AUTHOR) {
            if (!articleOwner) {
                throw violation(WorkflowErrorCode.OWNERSHIP_REQUIRED,
                        "An author must have an explicit assignment to this publication's story.");
            }
            if (action != EditorialAction.SUBMIT_FOR_REVIEW) {
                throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                        "Authors may only submit assigned stories for review.");
            }
            return;
        }
        if (role != PublicationRole.EDITOR && role != PublicationRole.ADMIN) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "The publication role cannot perform editorial workflow actions.");
        }
    }

    private void ensureRevisionExists(String articleId, String revisionId) {
        Integer found = jdbc.query("""
                SELECT 1
                FROM "ArticleRevision"
                WHERE "articleId" = ? AND "id" = ?
                """,
                rs -> rs.next() ? rs.getInt(1) : null,
                articleId,
                revisionId);
        if (found == null) {
            throw violation(WorkflowErrorCode.REVISION_MISMATCH,
                    "The target revision does not belong to this article.");
        }
    }

    private void requireCurrentHumanApproval(String articleId, String revisionId) {
        String latestDecision = jdbc.query("""
                SELECT "decision"::text
                FROM "ArticleRevisionApproval"
                WHERE "articleId" = ? AND "revisionId" = ?
                ORDER BY "decidedAt" DESC, "id" DESC
                LIMIT 1
                """,
                rs -> rs.next() ? rs.getString(1) : null,
                articleId,
                revisionId);
        if (!"APPROVED".equals(latestDecision)) {
            throw violation(WorkflowErrorCode.REVISION_NOT_APPROVED,
                    "Publishing requires an explicit, current human approval decision for this revision.");
        }
    }

    private String loadActorName(String userId) {
        try {
            return jdbc.queryForObject(
                    "SELECT \"name\" FROM \"User\" WHERE \"id\" = ?",
                    String.class,
                    userId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "The authenticated user no longer exists.");
        }
    }

    private void appendApprovalDecisionIfRequired(
            String reviewerUserId,
            String articleId,
            String revisionId,
            EditorialAction action,
            String note,
            Instant now) {
        String decision = switch (action) {
            case APPROVE_REVISION -> "APPROVED";
            case REJECT_REVISION -> "REJECTED";
            case REQUEST_CHANGES -> "CHANGES_REQUESTED";
            default -> null;
        };
        if (decision == null) return;

        jdbc.update("""
                INSERT INTO "ArticleRevisionApproval" (
                    "id", "articleId", "revisionId", "decision", "source",
                    "reviewerUserId", "note", "policyVersion", "decidedAt"
                )
                VALUES (?, ?, ?, ?::"RevisionDecision", 'HUMAN', ?, ?, ?, ?)
                """,
                "approval_" + token(),
                articleId,
                revisionId,
                decision,
                reviewerUserId,
                note,
                POLICY_VERSION,
                Timestamp.from(now));
    }

    private int updateArticleState(
            ArticleRow article,
            WorkflowDecision decision,
            long nextVersion,
            Timestamp localScheduledAt,
            Instant publishedAt,
            boolean clearPublishedAt) {
        String readerStatus;
        if (decision.status() == ArticleStatus.ARCHIVED) {
            readerStatus = "ARCHIVED";
        } else if (decision.publishedRevisionId() != null) {
            readerStatus = "PUBLISHED";
        } else {
            readerStatus = "DRAFT";
        }

        return jdbc.update("""
                UPDATE "Article"
                SET "status" = ?::"ArticleStatus",
                    "workflowStatus" = ?::"ArticleStatus",
                    "approvedRevisionId" = ?,
                    "scheduledRevisionId" = ?,
                    "publishedRevisionId" = ?,
                    "scheduledAt" = ?,
                    "publishedAt" = CASE
                        WHEN ? THEN ?
                        WHEN ? THEN NULL
                        ELSE "publishedAt"
                    END,
                    "aggregateVersion" = "aggregateVersion" + 1,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "id" = ?
                  AND "publicationId" = ?
                  AND "aggregateVersion" = ?
                """,
                readerStatus,
                decision.status().name(),
                decision.approvedRevisionId(),
                decision.scheduledRevisionId(),
                decision.publishedRevisionId(),
                localScheduledAt,
                publishedAt != null,
                publishedAt == null ? null : Timestamp.from(publishedAt),
                clearPublishedAt,
                article.id(),
                article.publicationId(),
                article.aggregateVersion());
    }

    private void copyRevisionToLegacyReaderProjection(String articleId, String revisionId) {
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
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The approved revision could not be projected to the reader record.");
        }
    }

    private void enqueueScheduledPublication(
            PublicationRow publication,
            ArticleRow article,
            String revisionId,
            Instant scheduledAt,
            String actorUserId,
            String commandKey) {
        int inserted = jdbc.update("""
                INSERT INTO "ScheduledPublicationJob" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "scheduledAt", "publicationTimeZone", "status", "idempotencyKey",
                    "attemptCount", "maxAttempts", "nextAttemptAt", "createdByUserId",
                    "createdAt", "updatedAt"
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 'READY', ?, 0, 8, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT ("articleId", "revisionId") DO UPDATE
                SET "organizationId" = EXCLUDED."organizationId",
                    "publicationId" = EXCLUDED."publicationId",
                    "scheduledAt" = EXCLUDED."scheduledAt",
                    "publicationTimeZone" = EXCLUDED."publicationTimeZone",
                    "status" = 'READY',
                    "idempotencyKey" = EXCLUDED."idempotencyKey",
                    "attemptCount" = 0,
                    "nextAttemptAt" = EXCLUDED."nextAttemptAt",
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "publishedAt" = NULL,
                    "lastError" = NULL,
                    "createdByUserId" = EXCLUDED."createdByUserId",
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "ScheduledPublicationJob"."status" IN ('CANCELLED', 'DEAD_LETTER', 'REQUIRES_REVIEW')
                """,
                "job_" + token(),
                publication.organizationId(),
                article.publicationId(),
                article.id(),
                revisionId,
                Timestamp.from(scheduledAt),
                publication.timeZone(),
                "schedule_" + sha256(commandKey + ":" + article.id() + ":" + revisionId),
                Timestamp.from(scheduledAt),
                actorUserId);
        if (inserted != 1) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "A durable scheduled-publication job already exists for this revision.");
        }
    }

    private void cancelOutstandingSchedule(ArticleRow article) {
        int cancelled = jdbc.update("""
                UPDATE "ScheduledPublicationJob"
                SET "status" = 'CANCELLED',
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "articleId" = ?
                  AND "revisionId" = ?
                  AND "status" IN ('READY', 'RETRY', 'LEASED')
                """,
                article.id(),
                article.scheduledRevisionId());
        if (cancelled != 1) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The scheduled workflow has no cancellable durable job.");
        }
    }

    private void appendAuditEvent(
            PublicationRow publication,
            String articleId,
            String revisionId,
            String actorUserId,
            String actorLabel,
            String eventType,
            ArticleRow article,
            WorkflowDecision decision,
            long aggregateVersion,
            String note,
            Instant now) {
        String payload = writeJson(Map.of(
                "previousWorkflowStatus", article.workflowStatus().name(),
                "workflowStatus", decision.status().name(),
                "previousRevisionId", article.currentRevisionId(),
                "targetRevisionId", revisionId,
                "approvedRevisionId", decision.approvedRevisionId() == null
                        ? "" : decision.approvedRevisionId(),
                "scheduledRevisionId", decision.scheduledRevisionId() == null
                        ? "" : decision.scheduledRevisionId(),
                "publishedRevisionId", decision.publishedRevisionId() == null
                        ? "" : decision.publishedRevisionId(),
                "aggregateVersion", aggregateVersion,
                "note", note));
        jdbc.update("""
                INSERT INTO "EditorialAuditEvent" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "actorUserId", "actorLabel", "eventType", "schemaVersion",
                    "payload", "occurredAt"
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?::jsonb, ?)
                """,
                "audit_" + token(),
                publication.organizationId(),
                article.publicationId(),
                articleId,
                revisionId,
                actorUserId,
                actorLabel,
                eventType,
                payload,
                Timestamp.from(now));
    }

    private void appendOutboxEvent(
            PublicationRow publication,
            String articleId,
            String revisionId,
            String eventType,
            ArticleRow article,
            WorkflowDecision decision,
            long aggregateVersion,
            Instant now) {
        String eventKey = articleId + ":" + aggregateVersion + ":" + eventType;
        String payload = writeJson(Map.of(
                "organizationId", publication.organizationId(),
                "publicationId", article.publicationId(),
                "articleId", articleId,
                "revisionId", revisionId,
                "eventType", eventType,
                "workflowStatus", decision.status().name(),
                "approvedRevisionId", decision.approvedRevisionId() == null
                        ? "" : decision.approvedRevisionId(),
                "scheduledRevisionId", decision.scheduledRevisionId() == null
                        ? "" : decision.scheduledRevisionId(),
                "publishedRevisionId", decision.publishedRevisionId() == null
                        ? "" : decision.publishedRevisionId(),
                "aggregateVersion", aggregateVersion));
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
                articleId,
                aggregateVersion,
                eventType,
                payload,
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private WorkflowCommandResult findIdempotentReplay(
            VerifiedEditorialActor actor,
            PublicationRow publication,
            String publicationId,
            String requestHash,
            String idempotencyKey) {
        Instant now = Instant.now();
        jdbc.update("""
                DELETE FROM "CommandIdempotency"
                WHERE "actorUserId" = ?
                  AND "organizationId" = ?
                  AND "publicationId" = ?
                  AND "operation" = ?
                  AND "idempotencyKey" = ?
                  AND "expiresAt" <= ?
                """,
                actor.userId(),
                publication.organizationId(),
                publicationId,
                OPERATION,
                idempotencyKey,
                Timestamp.from(now));

        int inserted = jdbc.update("""
                INSERT INTO "CommandIdempotency" (
                    "id", "actorUserId", "organizationId", "publicationId",
                    "operation", "idempotencyKey", "requestHash",
                    "createdAt", "expiresAt"
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (
                    "actorUserId", "organizationId", "publicationId",
                    "operation", "idempotencyKey"
                ) DO NOTHING
                """,
                "idem_" + token(),
                actor.userId(),
                publication.organizationId(),
                publicationId,
                OPERATION,
                idempotencyKey,
                requestHash,
                Timestamp.from(now),
                Timestamp.from(now.plusSeconds(24 * 60 * 60)));
        if (inserted == 1) return null;

        Map<String, Object> existing = jdbc.queryForMap("""
                SELECT "requestHash", "responsePayload"
                FROM "CommandIdempotency"
                WHERE "actorUserId" = ?
                  AND "organizationId" = ?
                  AND "publicationId" = ?
                  AND "operation" = ?
                  AND "idempotencyKey" = ?
                """,
                actor.userId(),
                publication.organizationId(),
                publicationId,
                OPERATION,
                idempotencyKey);

        if (!requestHash.equals(((String) existing.get("requestHash")).trim())) {
            throw violation(WorkflowErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This idempotency key was already used for a different request.");
        }
        Object response = existing.get("responsePayload");
        if (response == null) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "The original command has not completed. Retry with the same idempotency key.");
        }
        try {
            String json = response instanceof String text
                    ? text : response.toString();
            Map<?, ?> prior = objectMapper.readValue(json, Map.class);
            Object version = prior.get("aggregateVersion");
            Object replayedArticleId = prior.get("articleId");
            Object status = prior.get("status");
            Object currentRevisionId = prior.get("currentRevisionId");
            Object eventType = prior.get("eventType");
            if (!(version instanceof Number aggregateVersion)
                    || !(replayedArticleId instanceof String resultArticleId)
                    || !(status instanceof String resultStatus)
                    || !(currentRevisionId instanceof String resultCurrentRevision)
                    || !(eventType instanceof String resultEventType)) {
                throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                        "The stored workflow idempotency response is incomplete.");
            }
            return new WorkflowCommandResult(
                    resultArticleId,
                    ArticleStatus.valueOf(resultStatus),
                    aggregateVersion.longValue(),
                    resultCurrentRevision,
                    prior.get("approvedRevisionId") instanceof String value ? value : null,
                    prior.get("scheduledRevisionId") instanceof String value ? value : null,
                    prior.get("publishedRevisionId") instanceof String value ? value : null,
                    resultEventType,
                    true);
        } catch (JacksonException | IllegalArgumentException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The stored workflow idempotency response could not be read.");
        }
    }

    private void completeIdempotencyRecord(
            VerifiedEditorialActor actor,
            PublicationRow publication,
            String publicationId,
            EditorialWorkflowCommand command,
            String requestHash,
            WorkflowCommandResult result) {
        int updated = jdbc.update("""
                UPDATE "CommandIdempotency"
                SET "responseStatus" = 200,
                    "responsePayload" = ?::jsonb
                WHERE "actorUserId" = ?
                  AND "organizationId" = ?
                  AND "publicationId" = ?
                  AND "operation" = ?
                  AND "idempotencyKey" = ?
                  AND "requestHash" = ?
                  AND "responsePayload" IS NULL
                """,
                writeJson(result),
                actor.userId(),
                publication.organizationId(),
                publicationId,
                OPERATION,
                command.idempotencyKey(),
                requestHash);
        if (updated != 1) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The workflow idempotency record could not be completed.");
        }
    }

    private String hashCanonicalRequest(
            String publicationId,
            String articleId,
            EditorialWorkflowCommand command) {
        Map<String, Object> request = new TreeMap<>();
        request.put("publicationId", publicationId);
        request.put("articleId", articleId);
        request.put("targetRevisionId", command.targetRevisionId());
        request.put("expectedAggregateVersion", command.expectedAggregateVersion());
        request.put("action", command.action().name());
        request.put("scheduledAt", command.scheduledAt() == null
                ? null : command.scheduledAt().toString());
        request.put("note", command.note() == null ? "" : command.note().trim());
        return sha256(writeJson(request));
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "A workflow command payload could not be serialized.");
        }
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime.", exception);
        }
    }

    private void requireIdentifier(String value, String message) {
        if (value == null || value.isBlank()) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT, message);
        }
    }

    private WorkflowRuleViolation violation(WorkflowErrorCode code, String message) {
        return new WorkflowRuleViolation(code, message);
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record PublicationRow(
            String organizationId,
            String timeZone,
            Instant timeZoneConfirmedAt) {
    }

    private record Membership(PublicationRole role) {
    }

    private record ArticleRow(
            String id,
            String organizationId,
            String publicationId,
            String authorId,
            ArticleStatus workflowStatus,
            long aggregateVersion,
            String currentRevisionId,
            String approvedRevisionId,
            String scheduledRevisionId,
            String publishedRevisionId) {
    }
}
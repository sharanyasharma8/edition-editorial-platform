package com.edition.editorial.commands;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.edition.editorial.workflow.ArticleStatus;
import com.edition.editorial.workflow.PublicationRole;
import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

/**
 * Transactional draft-revision writer exposed only through the authenticated
 * internal Java service boundary and server-side Next.js BFF.
 *
 * The actor is an internal verified principal, and every permission is loaded
 * from PostgreSQL. Browser-supplied role, user ID or publication permission is
 * never accepted as authority.
 */
@Service
public class ArticleRevisionCommandService {

    private static final String SAVE_OPERATION = "article.revision.save";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final EditorialContentValidator contentValidator;

    public ArticleRevisionCommandService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            EditorialContentValidator contentValidator) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.contentValidator = contentValidator;
    }

    @Transactional
    public RevisionSaveResult saveDraftRevision(
            VerifiedEditorialActor actor,
            SaveArticleRevisionCommand command) {
        Objects.requireNonNull(actor, "verified actor is required");
        Objects.requireNonNull(command, "revision command is required");

        requireIdentifier(actor.userId(), "authenticated user ID is required");
        requireIdentifier(command.organizationId(), "organization ID is required");
        requireIdentifier(command.publicationId(), "publication ID is required");
        requireIdentifier(command.articleId(), "article ID is required");
        requireIdentifier(command.idempotencyKey(), "idempotency key is required");
        if (command.idempotencyKey().length() > 160) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT, "Idempotency keys must not exceed 160 characters.");
        }
        if (command.expectedAggregateVersion() < 1) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "An expected aggregate version is required.");
        }

        contentValidator.validate(command.content());

        String requestHash = hashCanonicalRequest(command);
        Membership membership = loadMembership(actor.userId(), command);
        lockPublicationForSlugUniqueness(command);
        ArticleRow article = loadArticleForUpdate(command);
        requireArticleEditPermission(
                actor.userId(), membership.role(), command.articleId(), command.publicationId(), article.status());

        // Revalidate current membership and assignment before returning a prior
        // idempotent result, but do not apply the expected-version check to a replay.
        RevisionSaveResult replay = findIdempotentReplay(actor, command, requestHash);
        if (replay != null) return replay;

        if (article.status() == ArticleStatus.ARCHIVED) {
            throw violation(WorkflowErrorCode.INVALID_TRANSITION,
                    "An archived story must be restored before it can be edited.");
        }
        if (article.aggregateVersion() != command.expectedAggregateVersion()) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "The story changed after it was opened. Reload the latest revision before saving.");
        }
        ensureSlugAvailable(command);

        String actorLabel = loadActorName(actor.userId());
        AuthorSnapshot authorSnapshot = loadAuthorSnapshot(article.authorId());
        int nextRevisionNumber = nextRevisionNumber(command.articleId());
        String revisionId = "rev_" + UUID.randomUUID().toString().replace("-", "");
        long newAggregateVersion = article.aggregateVersion() + 1;
        Instant now = Instant.now();

        String galleryJson = writeJson(
                command.content().galleryImages() == null ? List.of() : command.content().galleryImages());
        String seoJson = writeJson(
                command.content().seoMetadata() == null
                        ? Map.of() : new TreeMap<>(command.content().seoMetadata()));
        String contentHash = hashRevisionContent(command.content(), galleryJson, seoJson, authorSnapshot);

        insertImmutableRevision(
                article,
                command,
                actor.userId(),
                actorLabel,
                authorSnapshot,
                revisionId,
                nextRevisionNumber,
                now,
                galleryJson,
                seoJson,
                contentHash);

        boolean cancelledScheduledJob = cancelOutstandingSchedule(article, command.articleId());

        int updated = updateWorkingArticle(
                command,
                article,
                revisionId,
                newAggregateVersion,
                galleryJson);
        if (updated != 1) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "The article was changed by another command. Reload before saving.");
        }

        RevisionSaveResult result = new RevisionSaveResult(
                command.articleId(),
                revisionId,
                nextRevisionNumber,
                newAggregateVersion,
                ArticleStatus.DRAFT,
                article.publishedRevisionId(),
                contentHash,
                false);

        appendAuditEvent(
                article,
                actor.userId(),
                actorLabel,
                revisionId,
                newAggregateVersion,
                contentHash,
                cancelledScheduledJob,
                now);
        appendOutboxEvent(
                article,
                revisionId,
                newAggregateVersion,
                contentHash,
                cancelledScheduledJob,
                now);
        completeIdempotencyRecord(actor, command, requestHash, result);

        return result;
    }

    private Membership loadMembership(String userId, SaveArticleRevisionCommand command) {
        try {
            return jdbc.queryForObject("""
                    SELECT pm."role"::text AS "role"
                    FROM "PublicationMembership" pm
                    JOIN "OrganizationMembership" om
                      ON om."organizationId" = pm."organizationId"
                     AND om."userId" = pm."userId"
                    JOIN "Publication" p
                      ON p."organizationId" = pm."organizationId"
                     AND p."id" = pm."publicationId"
                    WHERE pm."userId" = ?
                      AND pm."organizationId" = ?
                      AND pm."publicationId" = ?
                      AND pm."status" = 'ACTIVE'
                      AND om."status" = 'ACTIVE'
                    FOR SHARE OF pm, om
                    """,
                    (rs, rowNum) -> new Membership(PublicationRole.valueOf(rs.getString("role"))),
                    userId,
                    command.organizationId(),
                    command.publicationId());
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.MEMBERSHIP_REQUIRED,
                    "An active organization and publication membership is required.");
        }
    }

    private void lockPublicationForSlugUniqueness(SaveArticleRevisionCommand command) {
        Integer locked = jdbc.queryForObject("""
                SELECT 1
                FROM "Publication"
                WHERE "id" = ?
                  AND "organizationId" = ?
                FOR UPDATE
                """, Integer.class, command.publicationId(), command.organizationId());
        if (locked == null) {
            throw violation(WorkflowErrorCode.ARTICLE_NOT_FOUND,
                    "The requested publication does not exist in this organization.");
        }
    }

    private ArticleRow loadArticleForUpdate(SaveArticleRevisionCommand command) {
        try {
            return jdbc.queryForObject("""
                    SELECT a."id", a."publicationId", p."organizationId", a."authorId", a."workflowStatus"::text AS "status",
                           a."aggregateVersion", a."currentRevisionId", a."publishedRevisionId",
                           a."approvedRevisionId", a."scheduledRevisionId"
                    FROM "Article" a
                    JOIN "Publication" p
                      ON p."id" = a."publicationId"
                    WHERE a."id" = ?
                      AND a."publicationId" = ?
                      AND p."organizationId" = ?
                    FOR UPDATE OF a
                    """,
                    (rs, rowNum) -> new ArticleRow(
                            rs.getString("id"),
                            rs.getString("publicationId"),
                            rs.getString("organizationId"),
                            rs.getString("authorId"),
                            ArticleStatus.valueOf(rs.getString("status")),
                            rs.getLong("aggregateVersion"),
                            rs.getString("currentRevisionId"),
                            rs.getString("publishedRevisionId"),
                            rs.getString("approvedRevisionId"),
                            rs.getString("scheduledRevisionId")),
                    command.articleId(),
                    command.publicationId(),
                    command.organizationId());
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.ARTICLE_NOT_FOUND,
                    "The story does not exist in the requested publication.");
        }
    }

    private void requireArticleEditPermission(
            String userId,
            PublicationRole role,
            String articleId,
            String publicationId,
            ArticleStatus articleStatus) {
        if (role == PublicationRole.EDITOR || role == PublicationRole.ADMIN) return;

        if (role != PublicationRole.AUTHOR) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "The publication role cannot edit article content.");
        }

        if (articleStatus == ArticleStatus.PUBLISHED || articleStatus == ArticleStatus.SCHEDULED) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "Authors cannot change a published or scheduled story.");
        }

        List<String> assignments = jdbc.query("""
                SELECT "id"
                FROM "ArticleContributorAssignment"
                WHERE "articleId" = ?
                  AND "publicationId" = ?
                  AND "userId" = ?
                  AND "role" IN ('PRIMARY_AUTHOR', 'CONTRIBUTOR')
                FOR SHARE
                """, (rs, rowNum) -> rs.getString("id"), articleId, publicationId, userId);

        if (assignments.isEmpty()) {
            throw violation(WorkflowErrorCode.OWNERSHIP_REQUIRED,
                    "An author must have an explicit assignment to this publication's story.");
        }
    }

    private void ensureSlugAvailable(SaveArticleRevisionCommand command) {
        Integer duplicates = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM "Article" a
                WHERE a."publicationId" = ?
                  AND a."id" <> ?
                  AND (
                    a."slug" = ?
                    OR EXISTS (
                        SELECT 1
                        FROM "ArticleRevision" r
                        WHERE r."articleId" = a."id"
                          AND r."id" IN (a."currentRevisionId", a."publishedRevisionId")
                          AND r."slug" = ?
                    )
                  )
                """,
                Integer.class,
                command.publicationId(),
                command.articleId(),
                command.content().slug(),
                command.content().slug());
        if (duplicates != null && duplicates > 0) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "Another story in this publication already uses that slug.");
        }
    }

    private AuthorSnapshot loadAuthorSnapshot(String authorId) {
        try {
            return jdbc.queryForObject("""
                    SELECT "name", "slug", "role", "bio", "avatar"
                    FROM "Author"
                    WHERE "id" = ?
                    """,
                    (rs, rowNum) -> new AuthorSnapshot(
                            rs.getString("name"),
                            rs.getString("slug"),
                            rs.getString("role"),
                            rs.getString("bio"),
                            rs.getString("avatar")),
                    authorId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The article author profile no longer exists.");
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

    private int nextRevisionNumber(String articleId) {
        Integer number = jdbc.queryForObject("""
                SELECT COALESCE(MAX("revisionNumber"), 0) + 1
                FROM "ArticleRevision"
                WHERE "articleId" = ?
                """, Integer.class, articleId);
        return number == null ? 1 : number;
    }

    private void insertImmutableRevision(
            ArticleRow article,
            SaveArticleRevisionCommand command,
            String userId,
            String actorLabel,
            AuthorSnapshot authorSnapshot,
            String revisionId,
            int revisionNumber,
            Instant now,
            String galleryJson,
            String seoJson,
            String contentHash) {
        ArticleRevisionContent content = command.content();

        jdbc.update((PreparedStatementCreator) connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO "ArticleRevision" (
                        "id", "articleId", "revisionNumber", "slug", "title", "dek",
                        "category", "tags", "body", "heroImage", "heroAlt", "imageCredit",
                        "galleryImages", "readMinutes", "featured", "seoMetadata",
                        "contentFormatVersion", "contentHash", "authorId",
                        "authorName", "authorSlug", "authorRole", "authorBio", "authorAvatar",
                        "createdByUserId", "createdByLabel", "createdAt"
                    )
                    VALUES (
                        ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb,
                        1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
                    )
                    """);
            statement.setString(1, revisionId);
            statement.setString(2, command.articleId());
            statement.setInt(3, revisionNumber);
            statement.setString(4, content.slug());
            statement.setString(5, content.title());
            statement.setString(6, content.dek());
            statement.setString(7, content.category());
            Array tags = connection.createArrayOf("text",
                    content.tags() == null ? new String[0] : content.tags().toArray(String[]::new));
            statement.setArray(8, tags);
            statement.setString(9, content.body());
            statement.setString(10, content.heroImage());
            statement.setString(11, content.heroAlt());
            statement.setString(12, content.imageCredit());
            statement.setString(13, galleryJson);
            statement.setInt(14, content.readMinutes());
            statement.setBoolean(15, content.featured());
            statement.setString(16, seoJson);
            statement.setString(17, contentHash);
            statement.setString(18, article.authorId());
            statement.setString(19, authorSnapshot.name());
            statement.setString(20, authorSnapshot.slug());
            statement.setString(21, authorSnapshot.role());
            statement.setString(22, authorSnapshot.bio());
            statement.setString(23, authorSnapshot.avatar());
            statement.setString(24, userId);
            statement.setString(25, actorLabel);
            statement.setTimestamp(26, Timestamp.from(now));
            return statement;
        });
    }

    private boolean cancelOutstandingSchedule(ArticleRow article, String articleId) {
        if (article.status() != ArticleStatus.SCHEDULED) return false;

        int cancelled = jdbc.update("""
                UPDATE "ScheduledPublicationJob"
                SET "status" = 'CANCELLED',
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "articleId" = ?
                  AND "revisionId" = ?
                  AND "status" IN ('READY', 'RETRY', 'LEASED')
                """, articleId, article.scheduledRevisionId());
        return cancelled > 0;
    }

    private int updateWorkingArticle(
            SaveArticleRevisionCommand command,
            ArticleRow article,
            String revisionId,
            long newVersion,
            String galleryJson) {
        ArticleRevisionContent content = command.content();
        return jdbc.update((PreparedStatementCreator) connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    UPDATE "Article"
                    SET "slug" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "slug" END,
                        "title" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "title" END,
                        "dek" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "dek" END,
                        "category" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "category" END,
                        "tags" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "tags" END,
                        "galleryImages" = CASE WHEN "publishedRevisionId" IS NULL THEN ?::jsonb ELSE "galleryImages" END,
                        "heroImage" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "heroImage" END,
                        "heroAlt" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "heroAlt" END,
                        "imageCredit" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "imageCredit" END,
                        "readMinutes" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "readMinutes" END,
                        "featured" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "featured" END,
                        "body" = CASE WHEN "publishedRevisionId" IS NULL THEN ? ELSE "body" END,
                        "status" = CASE WHEN "publishedRevisionId" IS NOT NULL THEN 'PUBLISHED'::"ArticleStatus" ELSE 'DRAFT'::"ArticleStatus" END,
                        "workflowStatus" = 'DRAFT',
                        "scheduledAt" = NULL,
                        "scheduledRevisionId" = NULL,
                        "currentRevisionId" = ?,
                        "aggregateVersion" = "aggregateVersion" + 1,
                        "updatedAt" = CURRENT_TIMESTAMP
                    WHERE "id" = ?
                      AND "publicationId" = ?
                      AND "aggregateVersion" = ?
                    """);
            statement.setString(1, content.slug());
            statement.setString(2, content.title());
            statement.setString(3, content.dek());
            statement.setString(4, content.category());
            Array tags = connection.createArrayOf("text",
                    content.tags() == null ? new String[0] : content.tags().toArray(String[]::new));
            statement.setArray(5, tags);
            statement.setString(6, galleryJson);
            statement.setString(7, content.heroImage());
            statement.setString(8, content.heroAlt());
            statement.setString(9, content.imageCredit());
            statement.setInt(10, content.readMinutes());
            statement.setBoolean(11, content.featured());
            statement.setString(12, content.body());
            statement.setString(13, revisionId);
            statement.setString(14, command.articleId());
            statement.setString(15, command.publicationId());
            statement.setLong(16, command.expectedAggregateVersion());
            return statement;
        });
    }

    private void appendAuditEvent(
            ArticleRow article,
            String actorUserId,
            String actorLabel,
            String revisionId,
            long aggregateVersion,
            String contentHash,
            boolean scheduleCancelled,
            Instant occurredAt) {
        String payload = writeJson(Map.of(
                "previousRevisionId", article.currentRevisionId(),
                "revisionId", revisionId,
                "aggregateVersion", aggregateVersion,
                "contentHash", contentHash,
                "scheduledPublicationCancelled", scheduleCancelled));

        jdbc.update("""
                INSERT INTO "EditorialAuditEvent" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "actorUserId", "actorLabel", "eventType", "schemaVersion",
                    "payload", "occurredAt"
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 'article.revision-created', 1, ?::jsonb, ?)
                """,
                "audit_" + UUID.randomUUID().toString().replace("-", ""),
                article.organizationId(),
                article.publicationId(),
                article.id(),
                revisionId,
                actorUserId,
                actorLabel,
                payload,
                Timestamp.from(occurredAt));
    }

    private void appendOutboxEvent(
            ArticleRow article,
            String revisionId,
            long aggregateVersion,
            String contentHash,
            boolean scheduleCancelled,
            Instant occurredAt) {
        String eventKey = article.id() + ":" + aggregateVersion + ":article.revision-created";
        String payload = writeJson(Map.of(
                "organizationId", article.organizationId(),
                "publicationId", article.publicationId(),
                "articleId", article.id(),
                "revisionId", revisionId,
                "aggregateVersion", aggregateVersion,
                "contentHash", contentHash,
                "scheduledPublicationCancelled", scheduleCancelled));

        jdbc.update("""
                INSERT INTO "TransactionalOutbox" (
                    "id", "eventKey", "aggregateType", "aggregateId",
                    "aggregateVersion", "eventType", "schemaVersion",
                    "payload", "status", "availableAt", "createdAt", "updatedAt"
                )
                VALUES (?, ?, 'Article', ?, ?, 'article.revision-created', 1,
                        ?::jsonb, 'PENDING', ?, ?, ?)
                """,
                "outbox_" + UUID.randomUUID().toString().replace("-", ""),
                eventKey,
                article.id(),
                aggregateVersion,
                payload,
                Timestamp.from(occurredAt),
                Timestamp.from(occurredAt),
                Timestamp.from(occurredAt));
    }

    private RevisionSaveResult findIdempotentReplay(
            VerifiedEditorialActor actor,
            SaveArticleRevisionCommand command,
            String requestHash) {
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
                command.organizationId(),
                command.publicationId(),
                SAVE_OPERATION,
                command.idempotencyKey(),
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
                "idem_" + UUID.randomUUID().toString().replace("-", ""),
                actor.userId(),
                command.organizationId(),
                command.publicationId(),
                SAVE_OPERATION,
                command.idempotencyKey(),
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
                command.organizationId(),
                command.publicationId(),
                SAVE_OPERATION,
                command.idempotencyKey());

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
            String json = response instanceof String text ? text : response.toString();
            RevisionSaveResult prior = objectMapper.readValue(json, RevisionSaveResult.class);
            return new RevisionSaveResult(
                    prior.articleId(),
                    prior.revisionId(),
                    prior.revisionNumber(),
                    prior.aggregateVersion(),
                    prior.status(),
                    prior.publishedRevisionId(),
                    prior.contentHash(),
                    true);
        } catch (JacksonException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The stored idempotency response could not be read.");
        }
    }

    private void completeIdempotencyRecord(
            VerifiedEditorialActor actor,
            SaveArticleRevisionCommand command,
            String requestHash,
            RevisionSaveResult result) {
        String response = writeJson(result);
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
                response,
                actor.userId(),
                command.organizationId(),
                command.publicationId(),
                SAVE_OPERATION,
                command.idempotencyKey(),
                requestHash);
        if (updated != 1) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The idempotency record could not be completed.");
        }
    }

    private String hashCanonicalRequest(SaveArticleRevisionCommand command) {
        Map<String, Object> request = new TreeMap<>();
        request.put("organizationId", command.organizationId());
        request.put("publicationId", command.publicationId());
        request.put("articleId", command.articleId());
        request.put("expectedAggregateVersion", command.expectedAggregateVersion());
        request.put("content", canonicalContent(command.content()));
        return sha256(writeJson(request));
    }

    private String hashRevisionContent(
            ArticleRevisionContent content,
            String galleryJson,
            String seoJson,
            AuthorSnapshot authorSnapshot) {
        Map<String, Object> revision = canonicalContent(content);
        revision.put("galleryJson", galleryJson);
        revision.put("seoJson", seoJson);
        revision.put("authorName", authorSnapshot.name());
        revision.put("authorSlug", authorSnapshot.slug());
        revision.put("authorRole", authorSnapshot.role());
        revision.put("authorBio", authorSnapshot.bio());
        revision.put("authorAvatar", authorSnapshot.avatar());
        return sha256(writeJson(revision));
    }

    private Map<String, Object> canonicalContent(ArticleRevisionContent content) {
        Map<String, Object> revision = new TreeMap<>();
        revision.put("slug", content.slug());
        revision.put("title", content.title());
        revision.put("dek", content.dek());
        revision.put("category", content.category());
        revision.put("tags", content.tags() == null ? List.of() : List.copyOf(content.tags()));
        revision.put("body", content.body());
        revision.put("heroImage", content.heroImage());
        revision.put("heroAlt", content.heroAlt());
        revision.put("imageCredit", content.imageCredit());
        revision.put("galleryImages", content.galleryImages() == null ? List.of() : content.galleryImages());
        revision.put("seoMetadata", content.seoMetadata() == null
                ? Map.of() : new TreeMap<>(content.seoMetadata()));
        revision.put("readMinutes", content.readMinutes());
        revision.put("featured", content.featured());
        return revision;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "Editorial metadata could not be serialized.");
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available in this runtime.", exception);
        }
    }

    private void requireIdentifier(String value, String message) {
        if (value == null || value.isBlank() || value.length() > 200) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT, message);
        }
    }

    private WorkflowRuleViolation violation(WorkflowErrorCode code, String message) {
        return new WorkflowRuleViolation(code, message);
    }

    private record AuthorSnapshot(String name, String slug, String role, String bio, String avatar) {
    }

    private record Membership(PublicationRole role) {
    }

    private record ArticleRow(
            String id,
            String publicationId,
            String organizationId,
            String authorId,
            ArticleStatus status,
            long aggregateVersion,
            String currentRevisionId,
            String publishedRevisionId,
            String approvedRevisionId,
            String scheduledRevisionId) {
    }
}

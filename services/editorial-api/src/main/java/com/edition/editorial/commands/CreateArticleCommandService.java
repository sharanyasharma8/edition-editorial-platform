package com.edition.editorial.commands;

import java.nio.charset.StandardCharsets;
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
 * Creates a first immutable draft revision and its working Article aggregate.
 * The article pointer, revision, author assignment, audit/outbox records and
 * idempotency response are committed together. Existing Prisma CMS routes are
 * not switched to this command until the single-writer migration gates pass.
 */
@Service
public class CreateArticleCommandService {

    private static final String OPERATION = "article.create";
    private static final String POLICY_VERSION = "article-create-v1";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final EditorialContentValidator contentValidator;

    public CreateArticleCommandService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            EditorialContentValidator contentValidator) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.contentValidator = contentValidator;
    }

    @Transactional
    public CreateArticleResult createDraft(
            VerifiedEditorialActor actor,
            String publicationId,
            CreateArticleCommand command) {
        if (actor == null || actor.userId() == null || actor.userId().isBlank()) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "A verified editorial actor is required.");
        }
        requireIdentifier(publicationId, "Publication ID is required.");
        if (command == null || command.content() == null) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "An article creation command and content are required.");
        }
        requireIdentifier(command.idempotencyKey(), "An idempotency key is required.");
        if (command.idempotencyKey().length() > 160) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "Idempotency keys must not exceed 160 characters.");
        }
        contentValidator.validate(command.content());

        Publication publication = loadPublicationForUpdate(publicationId);
        PublicationRole role = loadMembership(actor.userId(), publication, publicationId);
        String requestHash = hashRequest(publicationId, command.content());

        // Authorization is rechecked before returning a prior idempotent result.
        // Publication membership is the permission boundary for creating a draft.
        CreateArticleResult replay = findIdempotentReplay(
                actor.userId(),
                publication,
                publicationId,
                command.idempotencyKey(),
                requestHash);
        if (replay != null) return replay;

        ensureSlugAvailable(publicationId, command.content().slug());
        String actorName = loadActorName(actor.userId());
        AuthorProfile author = ensureAuthorProfile(actor.userId(), actorName, role);

        String articleId = "art_" + token();
        String revisionId = "rev_" + token();
        String galleryJson = writeJson(
                command.content().galleryImages() == null
                        ? List.of() : command.content().galleryImages());
        String seoJson = writeJson(
                command.content().seoMetadata() == null
                        ? Map.of() : new TreeMap<>(command.content().seoMetadata()));
        String contentHash = hashRevisionContent(command.content(), galleryJson, seoJson, author);
        Instant now = Instant.now();

        insertArticle(
                publicationId,
                articleId,
                revisionId,
                author.id(),
                command.content(),
                galleryJson);
        insertFirstRevision(
                articleId,
                revisionId,
                author,
                actor.userId(),
                actorName,
                command.content(),
                galleryJson,
                seoJson,
                contentHash);

        if (role == PublicationRole.AUTHOR) {
            assignCreatorAsPrimaryAuthor(
                    publication.organizationId(),
                    publicationId,
                    articleId,
                    actor.userId());
        }

        appendAuditEvent(
                publication,
                articleId,
                revisionId,
                actor.userId(),
                actorName,
                contentHash,
                now);
        appendOutboxEvent(
                publication,
                articleId,
                revisionId,
                contentHash,
                now);

        CreateArticleResult result = new CreateArticleResult(
                articleId,
                revisionId,
                1,
                1,
                ArticleStatus.DRAFT,
                contentHash,
                false);
        completeIdempotencyRecord(
                actor.userId(),
                publication,
                publicationId,
                command.idempotencyKey(),
                requestHash,
                result);
        return result;
    }

    private Publication loadPublicationForUpdate(String publicationId) {
        try {
            return jdbc.queryForObject("""
                    SELECT "id", "organizationId"
                    FROM "Publication"
                    WHERE "id" = ?
                    FOR UPDATE
                    """,
                    (rs, rowNum) -> new Publication(
                            rs.getString("id"),
                            rs.getString("organizationId")),
                    publicationId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.ARTICLE_NOT_FOUND,
                    "The requested publication does not exist.");
        }
    }

    private PublicationRole loadMembership(
            String userId,
            Publication publication,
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
                    (rs, rowNum) -> PublicationRole.valueOf(rs.getString("role")),
                    userId,
                    publication.organizationId(),
                    publicationId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.MEMBERSHIP_REQUIRED,
                    "An active organization and publication membership is required.");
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

    /**
     * Creates a distinct account-backed Author profile for newly created work.
     * Legacy Author profiles are not guessed from display names, email or slug.
     */
    private AuthorProfile ensureAuthorProfile(
            String userId,
            String actorName,
            PublicationRole publicationRole) {
        String identityHash = sha256(userId);
        String slug = "member-" + identityHash.substring(0, 20);
        String id = "author_" + identityHash.substring(0, 24);
        String profileRole = publicationRole == PublicationRole.AUTHOR
                ? "Contributor" : "Editor";

        jdbc.update("""
                INSERT INTO "Author" ("id", "slug", "name", "role", "bio", "avatar")
                VALUES (?, ?, ?, ?, '', '')
                ON CONFLICT ("slug") DO NOTHING
                """,
                id,
                slug,
                actorName,
                profileRole);

        try {
            String resolvedId = jdbc.queryForObject(
                    "SELECT \"id\" FROM \"Author\" WHERE \"slug\" = ?",
                    String.class,
                    slug);
            return jdbc.queryForObject("""
                    SELECT "id", "slug", "name", "role", "bio", "avatar"
                    FROM "Author"
                    WHERE "id" = ?
                    """,
                    (rs, rowNum) -> new AuthorProfile(
                            rs.getString("id"),
                            rs.getString("slug"),
                            rs.getString("name"),
                            rs.getString("role"),
                            rs.getString("bio"),
                            rs.getString("avatar")),
                    resolvedId);
        } catch (EmptyResultDataAccessException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The author profile could not be created.");
        }
    }

    private void ensureSlugAvailable(String publicationId, String slug) {
        Integer duplicates = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM "Article" a
                WHERE a."publicationId" = ?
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
                publicationId,
                slug,
                slug);
        if (duplicates != null && duplicates > 0) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT,
                    "Another story in this publication already uses that slug.");
        }
    }

    private void insertArticle(
            String publicationId,
            String articleId,
            String revisionId,
            String authorId,
            ArticleRevisionContent content,
            String galleryJson) {
        jdbc.update((PreparedStatementCreator) connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO "Article" (
                        "id", "slug", "title", "dek", "category", "tags",
                        "galleryImages", "heroImage", "heroAlt", "imageCredit",
                        "readMinutes", "featured", "status", "body",
                        "scheduledAt", "publishedAt", "createdAt", "updatedAt",
                        "publicationId", "authorId", "aggregateVersion",
                        "currentRevisionId", "publishedRevisionId",
                        "approvedRevisionId", "scheduledRevisionId", "workflowStatus"
                    )
                    VALUES (
                        ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?,
                        'DRAFT'::"ArticleStatus", ?, NULL, NULL,
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, ?, 1, ?, NULL, NULL, NULL,
                        'DRAFT'::"ArticleStatus"
                    )
                    """);
            statement.setString(1, articleId);
            statement.setString(2, content.slug());
            statement.setString(3, content.title());
            statement.setString(4, content.dek());
            statement.setString(5, content.category());
            Array tags = connection.createArrayOf(
                    "text",
                    content.tags() == null ? new String[0] : content.tags().toArray(String[]::new));
            statement.setArray(6, tags);
            statement.setString(7, galleryJson);
            statement.setString(8, content.heroImage());
            statement.setString(9, content.heroAlt());
            statement.setString(10, content.imageCredit());
            statement.setInt(11, content.readMinutes());
            statement.setBoolean(12, content.featured());
            statement.setString(13, content.body());
            statement.setString(14, publicationId);
            statement.setString(15, authorId);
            statement.setString(16, revisionId);
            return statement;
        });
    }

    private void insertFirstRevision(
            String articleId,
            String revisionId,
            AuthorProfile author,
            String actorUserId,
            String actorName,
            ArticleRevisionContent content,
            String galleryJson,
            String seoJson,
            String contentHash) {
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
                        ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb,
                        1, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP
                    )
                    """);
            statement.setString(1, revisionId);
            statement.setString(2, articleId);
            statement.setString(3, content.slug());
            statement.setString(4, content.title());
            statement.setString(5, content.dek());
            statement.setString(6, content.category());
            Array tags = connection.createArrayOf(
                    "text",
                    content.tags() == null ? new String[0] : content.tags().toArray(String[]::new));
            statement.setArray(7, tags);
            statement.setString(8, content.body());
            statement.setString(9, content.heroImage());
            statement.setString(10, content.heroAlt());
            statement.setString(11, content.imageCredit());
            statement.setString(12, galleryJson);
            statement.setInt(13, content.readMinutes());
            statement.setBoolean(14, content.featured());
            statement.setString(15, seoJson);
            statement.setString(16, contentHash);
            statement.setString(17, author.id());
            statement.setString(18, author.name());
            statement.setString(19, author.slug());
            statement.setString(20, author.role());
            statement.setString(21, author.bio());
            statement.setString(22, author.avatar());
            statement.setString(23, actorUserId);
            statement.setString(24, actorName);
            return statement;
        });
    }

    private void assignCreatorAsPrimaryAuthor(
            String organizationId,
            String publicationId,
            String articleId,
            String userId) {
        jdbc.update("""
                INSERT INTO "ArticleContributorAssignment" (
                    "id", "organizationId", "publicationId", "articleId",
                    "userId", "role", "assignedByUserId"
                )
                VALUES (?, ?, ?, ?, ?, 'PRIMARY_AUTHOR', ?)
                """,
                "assignment_" + token(),
                organizationId,
                publicationId,
                articleId,
                userId,
                userId);
    }

    private void appendAuditEvent(
            Publication publication,
            String articleId,
            String revisionId,
            String actorUserId,
            String actorName,
            String contentHash,
            Instant now) {
        String payload = writeJson(Map.of(
                "revisionNumber", 1,
                "aggregateVersion", 1,
                "contentHash", contentHash,
                "workflowStatus", ArticleStatus.DRAFT.name()));
        jdbc.update("""
                INSERT INTO "EditorialAuditEvent" (
                    "id", "organizationId", "publicationId", "articleId", "revisionId",
                    "actorUserId", "actorLabel", "eventType", "schemaVersion",
                    "payload", "occurredAt"
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 'article.created', 1, ?::jsonb, ?)
                """,
                "audit_" + token(),
                publication.organizationId(),
                publication.id(),
                articleId,
                revisionId,
                actorUserId,
                actorName,
                payload,
                Timestamp.from(now));
    }

    private void appendOutboxEvent(
            Publication publication,
            String articleId,
            String revisionId,
            String contentHash,
            Instant now) {
        String eventType = "article.created";
        String eventKey = articleId + ":1:" + eventType;
        String payload = writeJson(Map.of(
                "organizationId", publication.organizationId(),
                "publicationId", publication.id(),
                "articleId", articleId,
                "revisionId", revisionId,
                "aggregateVersion", 1,
                "contentHash", contentHash,
                "eventType", eventType));
        jdbc.update("""
                INSERT INTO "TransactionalOutbox" (
                    "id", "eventKey", "aggregateType", "aggregateId",
                    "aggregateVersion", "eventType", "schemaVersion",
                    "payload", "status", "availableAt", "createdAt", "updatedAt"
                )
                VALUES (?, ?, 'Article', ?, 1, ?, 1, ?::jsonb,
                        'PENDING', ?, ?, ?)
                """,
                "outbox_" + token(),
                eventKey,
                articleId,
                eventType,
                payload,
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private CreateArticleResult findIdempotentReplay(
            String actorUserId,
            Publication publication,
            String publicationId,
            String idempotencyKey,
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
                actorUserId,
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
                actorUserId,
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
                actorUserId,
                publication.organizationId(),
                publicationId,
                OPERATION,
                idempotencyKey);
        if (!requestHash.equals(((String) existing.get("requestHash")).trim())) {
            throw violation(WorkflowErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This idempotency key was already used for a different create request.");
        }

        Object response = existing.get("responsePayload");
        if (response == null) {
            throw violation(WorkflowErrorCode.CONCURRENT_MODIFICATION,
                    "The original create request has not completed. Retry with the same idempotency key.");
        }

        try {
            Map<?, ?> prior = objectMapper.readValue(response.toString(), Map.class);
            if (!(prior.get("articleId") instanceof String articleId)
                    || !(prior.get("revisionId") instanceof String revisionId)
                    || !(prior.get("contentHash") instanceof String contentHash)
                    || !(prior.get("status") instanceof String status)
                    || !(prior.get("revisionNumber") instanceof Number revisionNumber)
                    || !(prior.get("aggregateVersion") instanceof Number aggregateVersion)) {
                throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                        "The stored create idempotency response is incomplete.");
            }
            return new CreateArticleResult(
                    articleId,
                    revisionId,
                    revisionNumber.intValue(),
                    aggregateVersion.longValue(),
                    ArticleStatus.valueOf(status),
                    contentHash,
                    true);
        } catch (JacksonException | IllegalArgumentException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The stored create idempotency response could not be read.");
        }
    }

    private void completeIdempotencyRecord(
            String actorUserId,
            Publication publication,
            String publicationId,
            String idempotencyKey,
            String requestHash,
            CreateArticleResult result) {
        int updated = jdbc.update("""
                UPDATE "CommandIdempotency"
                SET "responseStatus" = 201,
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
                actorUserId,
                publication.organizationId(),
                publicationId,
                OPERATION,
                idempotencyKey,
                requestHash);
        if (updated != 1) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "The create idempotency record could not be completed.");
        }
    }

    private String hashRequest(String publicationId, ArticleRevisionContent content) {
        Map<String, Object> request = canonicalContent(content);
        request.put("publicationId", publicationId);
        return sha256(writeJson(request));
    }

    private String hashRevisionContent(
            ArticleRevisionContent content,
            String galleryJson,
            String seoJson,
            AuthorProfile author) {
        Map<String, Object> request = canonicalContent(content);
        request.put("galleryJson", galleryJson);
        request.put("seoJson", seoJson);
        request.put("authorName", author.name());
        request.put("authorSlug", author.slug());
        request.put("authorRole", author.role());
        request.put("authorBio", author.bio());
        request.put("authorAvatar", author.avatar());
        return sha256(writeJson(request));
    }

    private Map<String, Object> canonicalContent(ArticleRevisionContent content) {
        Map<String, Object> request = new TreeMap<>();
        request.put("slug", content.slug());
        request.put("title", content.title());
        request.put("dek", content.dek());
        request.put("category", content.category());
        request.put("tags", content.tags() == null ? List.of() : List.copyOf(content.tags()));
        request.put("body", content.body());
        request.put("heroImage", content.heroImage());
        request.put("heroAlt", content.heroAlt());
        request.put("imageCredit", content.imageCredit());
        request.put("galleryImages", content.galleryImages() == null
                ? List.of() : content.galleryImages());
        request.put("seoMetadata", content.seoMetadata() == null
                ? Map.of() : new TreeMap<>(content.seoMetadata()));
        request.put("readMinutes", content.readMinutes());
        request.put("featured", content.featured());
        return request;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw violation(WorkflowErrorCode.DATABASE_INVARIANT,
                    "Article metadata could not be serialized.");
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
        if (value == null || value.isBlank() || value.length() > 200) {
            throw violation(WorkflowErrorCode.INVALID_CONTENT, message);
        }
    }

    private WorkflowRuleViolation violation(WorkflowErrorCode code, String message) {
        return new WorkflowRuleViolation(code, message);
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record Publication(String id, String organizationId) {
    }

    private record AuthorProfile(
            String id,
            String slug,
            String name,
            String role,
            String bio,
            String avatar) {
    }
}
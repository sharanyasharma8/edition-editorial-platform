package com.edition.editorial.reader;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Public readers are projected exclusively from Article.publishedRevisionId.
 * A newer draft/current revision never replaces the currently published copy.
 */
@Service
public class PublishedArticleQueryService {

    private static final int DEFAULT_LIMIT = 24;
    private static final int MAX_LIMIT = 48;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public PublishedArticleQueryService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public PublishedArticlePage list(
            String publicationSlug,
            String category,
            String tag,
            String query,
            Integer requestedLimit) {
        int limit = normalizeLimit(requestedLimit);
        String normalizedQuery = normalizeQuery(query);
        List<PublishedArticle> articles = jdbc.query("""
                SELECT a."id", r."slug", p."slug" AS "brand",
                       r."title", r."dek", r."category", r."tags",
                       r."galleryImages"::text AS "galleryImages",
                       r."heroImage", r."heroAlt", r."imageCredit",
                       r."authorName", r."authorSlug", r."authorRole",
                       r."authorBio", r."authorAvatar",
                       a."publishedAt", r."createdAt" AS "revisionCreatedAt",
                       r."readMinutes", r."featured", r."body"
                FROM "Article" a
                JOIN "Publication" p ON p."id" = a."publicationId"
                JOIN "ArticleRevision" r
                  ON r."articleId" = a."id"
                 AND r."id" = a."publishedRevisionId"
                WHERE p."slug" = ?
                  AND a."status" = 'PUBLISHED'
                  AND a."publishedRevisionId" IS NOT NULL
                  AND (? IS NULL OR lower(r."category") = lower(?))
                  AND (? IS NULL OR ? = ANY(r."tags"))
                  AND (
                    ? IS NULL OR
                    POSITION(lower(?) IN lower(concat_ws(
                        ' ', r."title", r."dek", r."body", array_to_string(r."tags", ' ')
                    ))) > 0
                  )
                ORDER BY r."featured" DESC, a."publishedAt" DESC, a."id" ASC
                LIMIT ?
                """,
                articleRowMapper(),
                publicationSlug,
                category, category,
                tag, tag,
                normalizedQuery, normalizedQuery,
                limit);

        return new PublishedArticlePage(articles, loadPublicationEpoch(publicationSlug));
    }

    @Transactional(readOnly = true)
    public PublishedArticle findBySlug(String publicationSlug, String articleSlug) {
        try {
            return jdbc.queryForObject("""
                    SELECT a."id", r."slug", p."slug" AS "brand",
                           r."title", r."dek", r."category", r."tags",
                           r."galleryImages"::text AS "galleryImages",
                           r."heroImage", r."heroAlt", r."imageCredit",
                           r."authorName", r."authorSlug", r."authorRole",
                           r."authorBio", r."authorAvatar",
                           a."publishedAt", r."createdAt" AS "revisionCreatedAt",
                           r."readMinutes", r."featured", r."body"
                    FROM "Article" a
                    JOIN "Publication" p ON p."id" = a."publicationId"
                    JOIN "ArticleRevision" r
                      ON r."articleId" = a."id"
                     AND r."id" = a."publishedRevisionId"
                    WHERE p."slug" = ?
                      AND r."slug" = ?
                      AND a."status" = 'PUBLISHED'
                      AND a."publishedRevisionId" IS NOT NULL
                    LIMIT 1
                    """,
                    articleRowMapper(),
                    publicationSlug,
                    articleSlug);
        } catch (EmptyResultDataAccessException exception) {
            return null;
        }
    }

    private long loadPublicationEpoch(String publicationSlug) {
        try {
            Long epoch = jdbc.queryForObject("""
                    SELECT e."epoch"
                    FROM "PublicationCacheEpoch" e
                    JOIN "Publication" p ON p."id" = e."publicationId"
                    WHERE p."slug" = ?
                    """,
                    Long.class,
                    publicationSlug);
            return epoch == null ? 0 : epoch;
        } catch (EmptyResultDataAccessException exception) {
            // The reader API is enabled only after V8 is adopted. Missing epoch
            // state therefore signals a schema/configuration problem, not epoch 0.
            throw new IllegalStateException(
                    "The publication cache epoch has not been initialized for this publication.", exception);
        }
    }

    private RowMapper<PublishedArticle> articleRowMapper() {
        return (rs, rowNum) -> new PublishedArticle(
                rs.getString("id"),
                rs.getString("slug"),
                rs.getString("brand"),
                rs.getString("title"),
                rs.getString("dek"),
                rs.getString("category"),
                readTags(rs.getArray("tags")),
                readGallery(rs.getString("galleryImages")),
                rs.getString("heroImage"),
                rs.getString("heroAlt"),
                rs.getString("imageCredit"),
                new PublishedArticle.Author(
                        rs.getString("authorName"),
                        rs.getString("authorSlug"),
                        rs.getString("authorRole"),
                        rs.getString("authorBio"),
                        rs.getString("authorAvatar")),
                rs.getTimestamp("publishedAt").toInstant(),
                rs.getTimestamp("revisionCreatedAt").toInstant(),
                rs.getInt("readMinutes"),
                rs.getBoolean("featured"),
                "PUBLISHED",
                rs.getString("body"));
    }

    private List<String> readTags(Array tagsArray) throws SQLException {
        if (tagsArray == null) return List.of();
        Object raw = tagsArray.getArray();
        if (raw instanceof String[] values) return List.of(values);
        if (raw instanceof Object[] values) {
            List<String> tags = new ArrayList<>(values.length);
            for (Object value : values) if (value != null) tags.add(value.toString());
            return List.copyOf(tags);
        }
        return List.of();
    }

    private List<PublishedArticle.GalleryImage> readGallery(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            PublishedArticle.GalleryImage[] images =
                    objectMapper.readValue(json, PublishedArticle.GalleryImage[].class);
            return List.of(images);
        } catch (JacksonException exception) {
            throw new IllegalStateException("A published revision contains invalid gallery metadata.", exception);
        }
    }

    private int normalizeLimit(Integer requested) {
        if (requested == null) return DEFAULT_LIMIT;
        return Math.min(MAX_LIMIT, Math.max(1, requested));
    }

    private String normalizeQuery(String query) {
        if (query == null) return null;
        String value = query.trim();
        if (value.isEmpty()) return null;
        return value.substring(0, Math.min(value.length(), 120));
    }
}
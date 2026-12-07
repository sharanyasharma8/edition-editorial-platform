-- Read-only data-integrity checks for a Prisma -> Flyway schema adoption.
-- Run on both the source snapshot and the post-migration target.
-- A successful report requires every orphan count below to be zero.
\set ON_ERROR_STOP on

SELECT 'Publication' AS entity, COUNT(*)::bigint AS row_count FROM "Publication"
UNION ALL
SELECT 'User', COUNT(*)::bigint FROM "User"
UNION ALL
SELECT 'Author', COUNT(*)::bigint FROM "Author"
UNION ALL
SELECT 'Article', COUNT(*)::bigint FROM "Article"
UNION ALL
SELECT 'ArticleVersion', COUNT(*)::bigint FROM "ArticleVersion"
UNION ALL
SELECT 'MediaAsset', COUNT(*)::bigint FROM "MediaAsset"
ORDER BY entity;

SELECT
    (SELECT COUNT(*) FROM "Article" a
       LEFT JOIN "Publication" p ON p."id" = a."publicationId"
       WHERE p."id" IS NULL) AS "articlesWithoutPublication",
    (SELECT COUNT(*) FROM "Article" a
       LEFT JOIN "Author" au ON au."id" = a."authorId"
       WHERE au."id" IS NULL) AS "articlesWithoutAuthor",
    (SELECT COUNT(*) FROM "ArticleVersion" v
       LEFT JOIN "Article" a ON a."id" = v."articleId"
       WHERE a."id" IS NULL) AS "versionsWithoutArticle";

-- This schema stores hero and gallery references as URLs rather than foreign keys.
-- Report local media references separately; remote Unsplash/CDN assets are not
-- expected to have a MediaAsset row.
SELECT
    COUNT(*) FILTER (
        WHERE a."heroImage" LIKE '/api/media/%'
          AND NOT EXISTS (SELECT 1 FROM "MediaAsset" m WHERE m."url" = a."heroImage")
    ) AS "missingLocalHeroAssetRows",
    COUNT(*) FILTER (
        WHERE EXISTS (
            SELECT 1
            FROM jsonb_array_elements(COALESCE(a."galleryImages", '[]'::jsonb)) AS image
            WHERE image->>'src' LIKE '/api/media/%'
              AND NOT EXISTS (
                  SELECT 1 FROM "MediaAsset" m WHERE m."url" = image->>'src'
              )
        )
    ) AS "articlesWithMissingLocalGalleryAssetRows"
FROM "Article" a;

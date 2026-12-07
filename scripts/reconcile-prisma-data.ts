import { createHash } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";
import { PrismaClient, type Prisma as PrismaTypes } from "@prisma/client";

type EntityName = "Publication" | "User" | "Author" | "Article" | "ArticleVersion" | "MediaAsset";

type EntitySummary = {
  rows: number;
  sha256: string;
};

type ReconciliationReport = {
  schema: "edition-prisma-legacy-v1";
  generatedAt: string;
  entities: Record<EntityName, EntitySummary>;
  relationships: {
    articlesWithoutPublication: number;
    articlesWithoutAuthor: number;
    versionsWithoutArticle: number;
    missingLocalHeroAssetRows: number;
    articlesWithMissingLocalGalleryAssetRows: number;
  };
};

const prisma = new PrismaClient();

function canonicalize(value: unknown): unknown {
  if (value instanceof Date) return value.toISOString();
  if (typeof value === "bigint") return value.toString();
  if (Array.isArray(value)) return value.map(canonicalize);
  if (value !== null && typeof value === "object") {
    return Object.fromEntries(
      Object.entries(value as Record<string, unknown>)
        .sort(([left], [right]) => left.localeCompare(right))
        .map(([key, nested]) => [key, canonicalize(nested)]),
    );
  }
  return value;
}

function summariseRows(rows: unknown[]): EntitySummary {
  const canonicalRows = rows.map(canonicalize);
  const digest = createHash("sha256")
    .update(JSON.stringify(canonicalRows), "utf8")
    .digest("hex");

  return { rows: rows.length, sha256: digest };
}

/**
 * Read every entity and relationship count in one PostgreSQL repeatable-read
 * transaction so concurrent writes cannot produce a mixed-time reconciliation.
 * The report contains counts and digests only; raw records and password hashes
 * are never written to disk or printed.
 */
async function buildReport(): Promise<ReconciliationReport> {
  return prisma.$transaction(async (tx) => {
    const [
      publications,
      users,
      authors,
      articles,
      versions,
      mediaAssets,
      relationshipRows,
    ] = await Promise.all([
      tx.publication.findMany({ orderBy: { id: "asc" } }),
      tx.user.findMany({ orderBy: { id: "asc" } }),
      tx.author.findMany({ orderBy: { id: "asc" } }),
      tx.article.findMany({ orderBy: { id: "asc" } }),
      tx.articleVersion.findMany({ orderBy: { id: "asc" } }),
      tx.mediaAsset.findMany({ orderBy: { id: "asc" } }),
      tx.$queryRaw<Array<{
        articlesWithoutPublication: bigint;
        articlesWithoutAuthor: bigint;
        versionsWithoutArticle: bigint;
        missingLocalHeroAssetRows: bigint;
        articlesWithMissingLocalGalleryAssetRows: bigint;
      }>>`
        SELECT
          (SELECT COUNT(*) FROM "Article" a
            LEFT JOIN "Publication" p ON p."id" = a."publicationId"
            WHERE p."id" IS NULL) AS "articlesWithoutPublication",
          (SELECT COUNT(*) FROM "Article" a
            LEFT JOIN "Author" au ON au."id" = a."authorId"
            WHERE au."id" IS NULL) AS "articlesWithoutAuthor",
          (SELECT COUNT(*) FROM "ArticleVersion" v
            LEFT JOIN "Article" a ON a."id" = v."articleId"
            WHERE a."id" IS NULL) AS "versionsWithoutArticle",
          (SELECT COUNT(*) FROM "Article" a
            WHERE a."heroImage" LIKE '/api/media/%'
              AND NOT EXISTS (
                SELECT 1 FROM "MediaAsset" m WHERE m."url" = a."heroImage"
              )) AS "missingLocalHeroAssetRows",
          (SELECT COUNT(*) FROM "Article" a
            WHERE EXISTS (
              SELECT 1
              FROM jsonb_array_elements(COALESCE(a."galleryImages", '[]'::jsonb)) AS image
              WHERE image->>'src' LIKE '/api/media/%'
                AND NOT EXISTS (
                  SELECT 1 FROM "MediaAsset" m WHERE m."url" = image->>'src'
                )
            )) AS "articlesWithMissingLocalGalleryAssetRows"
      `,
    ]);

    const relationship = relationshipRows[0];
    return {
      schema: "edition-prisma-legacy-v1",
      generatedAt: new Date().toISOString(),
      entities: {
        Publication: summariseRows(publications),
        User: summariseRows(users),
        Author: summariseRows(authors),
        Article: summariseRows(articles),
        ArticleVersion: summariseRows(versions),
        MediaAsset: summariseRows(mediaAssets),
      },
      relationships: {
        articlesWithoutPublication: Number(relationship.articlesWithoutPublication),
        articlesWithoutAuthor: Number(relationship.articlesWithoutAuthor),
        versionsWithoutArticle: Number(relationship.versionsWithoutArticle),
        missingLocalHeroAssetRows: Number(relationship.missingLocalHeroAssetRows),
        articlesWithMissingLocalGalleryAssetRows: Number(relationship.articlesWithMissingLocalGalleryAssetRows),
      },
    };
  }, { isolationLevel: "RepeatableRead" satisfies PrismaTypes.TransactionIsolationLevel });
}

function compareReports(
  before: ReconciliationReport,
  after: ReconciliationReport,
): string[] {
  const differences: string[] = [];

  for (const name of Object.keys(before.entities) as EntityName[]) {
    const prior = before.entities[name];
    const current = after.entities[name];
    if (prior.rows !== current.rows) {
      differences.push(`${name}: row count ${prior.rows} -> ${current.rows}`);
    }
    if (prior.sha256 !== current.sha256) {
      differences.push(`${name}: SHA-256 changed`);
    }
  }

  for (const key of Object.keys(before.relationships) as Array<keyof ReconciliationReport["relationships"]>) {
    if (before.relationships[key] !== after.relationships[key]) {
      differences.push(`${key}: ${before.relationships[key]} -> ${after.relationships[key]}`);
    }
  }

  return differences;
}

async function main() {
  if (!process.env.DATABASE_URL) {
    throw new Error("DATABASE_URL must point to the database being reconciled.");
  }

  const args = process.argv.slice(2);
  const outputIndex = args.indexOf("--output");
  const compareIndex = args.indexOf("--compare");
  const outputPath = outputIndex >= 0 ? args[outputIndex + 1] : undefined;
  const comparePath = compareIndex >= 0 ? args[compareIndex + 1] : undefined;

  if (outputIndex >= 0 && !outputPath) {
    throw new Error("Pass a path after --output.");
  }
  if (compareIndex >= 0 && !comparePath) {
    throw new Error("Pass a report path after --compare.");
  }

  const report = await buildReport();
  const differences: string[] = [];

  if (comparePath) {
    const previous = JSON.parse(await readFile(comparePath, "utf8")) as ReconciliationReport;
    differences.push(...compareReports(previous, report));
  }

  const output = {
    ...report,
    comparison: comparePath
      ? { comparedWith: comparePath, identical: differences.length === 0, differences }
      : undefined,
  };
  const json = `${JSON.stringify(output, null, 2)}\n`;

  if (outputPath) await writeFile(outputPath, json, { encoding: "utf8", flag: "wx" });
  process.stdout.write(json);

  if (differences.length > 0) process.exitCode = 2;
}

main()
  .catch((error: unknown) => {
    process.stderr.write(`${error instanceof Error ? error.stack : String(error)}\n`);
    process.exitCode = 1;
  })
  .finally(async () => prisma.$disconnect());

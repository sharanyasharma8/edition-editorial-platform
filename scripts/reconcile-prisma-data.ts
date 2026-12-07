import { createHash } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";
import { PrismaClient, type Prisma as PrismaTypes } from "@prisma/client";

type EntityName = "Publication" | "User" | "Author" | "Article" | "ArticleVersion" | "MediaAsset";

type EntitySummary = {
  rows: number;
  sha256: string;
};

type MediaBlobSummary = {
  rows: number;
  bytes: number;
  sha256: string;
};

type ReconciliationReport = {
  schema: "edition-prisma-legacy-v1";
  generatedAt: string;
  entities: Record<EntityName, EntitySummary>;
  mediaBlobs: MediaBlobSummary;
  relationships: {
    articlesWithoutPublication: number;
    articlesWithoutAuthor: number;
    versionsWithoutArticle: number;
    missingLocalHeroAssetRows: number;
    articlesWithMissingLocalGalleryAssetRows: number;
  };
};

const prisma = new PrismaClient();
const EMPTY_MEDIA_BLOBS: MediaBlobSummary = {
  rows: 0,
  bytes: 0,
  sha256: createHash("sha256").digest("hex"),
};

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
 * Hash binary media one row at a time. Never materialize the full media library
 * in memory, and never put raw image bytes into the reconciliation artifact.
 */
async function summariseMediaBlobs(
  tx: PrismaTypes.TransactionClient,
  hasDataColumn: boolean,
): Promise<MediaBlobSummary> {
  if (!hasDataColumn) return EMPTY_MEDIA_BLOBS;

  const digest = createHash("sha256");
  let cursor: string | undefined;
  let rows = 0;
  let bytes = 0;

  while (true) {
    const batch = await tx.mediaAsset.findMany({
      where: {
        data: { not: null },
        ...(cursor ? { id: { gt: cursor } } : {}),
      },
      orderBy: { id: "asc" },
      take: 1,
      select: { id: true, data: true },
    });
    if (batch.length === 0) break;

    const asset = batch[0];
    if (!asset.data) {
      cursor = asset.id;
      continue;
    }

    const content = Buffer.from(asset.data);
    digest.update(asset.id, "utf8");
    digest.update("\0", "utf8");
    digest.update(createHash("sha256").update(content).digest());
    rows += 1;
    bytes += content.byteLength;
    cursor = asset.id;
  }

  return { rows, bytes, sha256: digest.digest("hex") };
}

/**
 * Read every legacy entity and relationship count in one PostgreSQL
 * repeatable-read transaction so concurrent writes cannot produce a mixed-time
 * reconciliation. Metadata is hashed separately from any optional binary data.
 * Raw records, image bytes and password hashes are never written to disk/logs.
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
      mediaDataColumnRows,
    ] = await Promise.all([
      tx.publication.findMany({ orderBy: { id: "asc" } }),
      tx.user.findMany({ orderBy: { id: "asc" } }),
      tx.author.findMany({ orderBy: { id: "asc" } }),
      tx.article.findMany({ orderBy: { id: "asc" } }),
      tx.articleVersion.findMany({ orderBy: { id: "asc" } }),
      tx.mediaAsset.findMany({
        orderBy: { id: "asc" },
        select: {
          id: true,
          url: true,
          alt: true,
          credit: true,
          name: true,
          mime: true,
          bytes: true,
          uploadedBy: true,
          width: true,
          height: true,
          createdAt: true,
        },
      }),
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
      tx.$queryRaw<Array<{ hasDataColumn: boolean }>>`
        SELECT EXISTS (
          SELECT 1
          FROM information_schema.columns
          WHERE table_schema = current_schema()
            AND table_name = 'MediaAsset'
            AND column_name = 'data'
        ) AS "hasDataColumn"
      `,
    ]);

    const relationship = relationshipRows[0];
    const mediaBlobs = await summariseMediaBlobs(tx, mediaDataColumnRows[0]?.hasDataColumn === true);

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
      mediaBlobs,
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

  const priorMedia = before.mediaBlobs ?? EMPTY_MEDIA_BLOBS;
  if (priorMedia.rows !== after.mediaBlobs.rows) {
    differences.push(`media blobs: row count ${priorMedia.rows} -> ${after.mediaBlobs.rows}`);
  }
  if (priorMedia.bytes !== after.mediaBlobs.bytes) {
    differences.push(`media blobs: byte count ${priorMedia.bytes} -> ${after.mediaBlobs.bytes}`);
  }
  if (priorMedia.sha256 !== after.mediaBlobs.sha256) {
    differences.push("media blobs: SHA-256 changed");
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

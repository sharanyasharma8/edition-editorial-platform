-- Durable cache invalidation cursor maintained by the transactional outbox consumer.
-- Readers can observe a monotonic publication epoch without relying on best-effort
-- in-process cache eviction or a transient PostgreSQL NOTIFY message.
CREATE TABLE "PublicationCacheEpoch" (
    "publicationId" TEXT NOT NULL,
    "epoch" BIGINT NOT NULL DEFAULT 0,
    "updatedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "PublicationCacheEpoch_pkey" PRIMARY KEY ("publicationId"),
    CONSTRAINT "PublicationCacheEpoch_publication_fkey"
        FOREIGN KEY ("publicationId") REFERENCES "Publication"("id")
        ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT "PublicationCacheEpoch_epoch_check" CHECK ("epoch" >= 0)
);

INSERT INTO "PublicationCacheEpoch" ("publicationId", "epoch")
SELECT "id", 0 FROM "Publication";

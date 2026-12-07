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


-- New publications created after V8 must receive a durable cache cursor too.
CREATE OR REPLACE FUNCTION ensure_publication_cache_epoch()
RETURNS TRIGGER AS $$
BEGIN
    INSERT INTO "PublicationCacheEpoch" ("publicationId", "epoch")
    VALUES (NEW."id", 0)
    ON CONFLICT ("publicationId") DO NOTHING;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER "Publication_create_cache_epoch_trigger"
AFTER INSERT ON "Publication"
FOR EACH ROW
EXECUTE FUNCTION ensure_publication_cache_epoch();

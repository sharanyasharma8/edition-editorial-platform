package com.edition.editorial.outbox;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Durable, at-least-once outbox dispatcher.
 *
 * The first consumer advances a publication-scoped cache epoch. Its receipt
 * and epoch increment are committed together, so retries cannot increment the
 * same event more than once. Consumers can poll the monotonic epoch after a
 * reconnect; this does not rely on a best-effort in-process cache clear.
 */
@Component
@ConditionalOnProperty(name = "edition.workers.enabled", havingValue = "true")
public class EditorialOutboxWorker {

    private static final String CONSUMER_NAME = "publication-cache-epoch-v1";
    private static final int BATCH_SIZE = 25;
    private static final int LEASE_SECONDS = 60;
    private static final int MAX_ATTEMPTS = 8;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;

    public EditorialOutboxWorker(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "\${edition.outbox.poll-delay-ms:5000}")
    public void poll() {
        String owner = "outbox-" + UUID.randomUUID().toString().replace("-", "");
        List<String> eventIds = transactions.execute(status -> claimBatch(owner));
        if (eventIds == null || eventIds.isEmpty()) return;

        for (String eventId : eventIds) {
            try {
                transactions.execute(status -> {
                    dispatch(eventId, owner);
                    return Boolean.TRUE;
                });
            } catch (RuntimeException exception) {
                transactions.execute(status -> {
                    recordFailure(eventId, owner, exception);
                    return Boolean.TRUE;
                });
            }
        }
    }

    private List<String> claimBatch(String owner) {
        List<String> ids = jdbc.query("""
                SELECT "id"
                FROM "TransactionalOutbox"
                WHERE (
                    "status" = 'PENDING'
                    AND "availableAt" <= CURRENT_TIMESTAMP
                ) OR (
                    "status" = 'LEASED'
                    AND "leaseExpiresAt" <= CURRENT_TIMESTAMP
                )
                ORDER BY "availableAt", "createdAt"
                FOR UPDATE SKIP LOCKED
                LIMIT ?
                """,
                (rs, rowNum) -> rs.getString("id"),
                BATCH_SIZE);

        for (String id : ids) {
            jdbc.update("""
                    UPDATE "TransactionalOutbox"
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

    private void dispatch(String eventId, String owner) {
        Map<String, Object> event = jdbc.queryForMap("""
                SELECT "status"::text AS "status",
                       "leaseOwner",
                       "payload"::text AS "payload"
                FROM "TransactionalOutbox"
                WHERE "id" = ?
                FOR UPDATE
                """,
                eventId);

        if (!"LEASED".equals(event.get("status")) || !owner.equals(event.get("leaseOwner"))) {
            return;
        }

        Map<?, ?> payload;
        try {
            payload = objectMapper.readValue((String) event.get("payload"), Map.class);
        } catch (JacksonException | ClassCastException exception) {
            throw new IllegalStateException("The outbox payload is not valid JSON.", exception);
        }

        Object publication = payload.get("publicationId");
        if (!(publication instanceof String publicationId) || publicationId.isBlank()) {
            throw new IllegalStateException("The outbox event has no publication scope.");
        }

        int receiptInserted = jdbc.update("""
                INSERT INTO "OutboxConsumerReceipt" ("consumerName", "eventId", "processedAt")
                VALUES (?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT ("consumerName", "eventId") DO NOTHING
                """,
                CONSUMER_NAME,
                eventId);

        if (receiptInserted == 1) {
            jdbc.update("""
                    INSERT INTO "PublicationCacheEpoch" ("publicationId", "epoch", "updatedAt")
                    VALUES (?, 1, CURRENT_TIMESTAMP)
                    ON CONFLICT ("publicationId") DO UPDATE
                    SET "epoch" = "PublicationCacheEpoch"."epoch" + 1,
                        "updatedAt" = CURRENT_TIMESTAMP
                    """,
                    publicationId);
        }

        int delivered = jdbc.update("""
                UPDATE "TransactionalOutbox"
                SET "status" = 'DELIVERED',
                    "deliveredAt" = CURRENT_TIMESTAMP,
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "lastError" = NULL,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "id" = ?
                  AND "status" = 'LEASED'
                  AND "leaseOwner" = ?
                """,
                eventId,
                owner);
        if (delivered != 1) {
            throw new IllegalStateException("The leased outbox event could not be acknowledged.");
        }
    }

    private void recordFailure(String eventId, String owner, RuntimeException failure) {
        Map<String, Object> event;
        try {
            event = jdbc.queryForMap("""
                    SELECT "attemptCount"
                    FROM "TransactionalOutbox"
                    WHERE "id" = ? AND "status" = 'LEASED' AND "leaseOwner" = ?
                    FOR UPDATE
                    """,
                    eventId,
                    owner);
        } catch (org.springframework.dao.EmptyResultDataAccessException ignored) {
            return;
        }

        int attempts = ((Number) event.get("attemptCount")).intValue() + 1;
        boolean deadLetter = attempts >= MAX_ATTEMPTS;
        long delaySeconds = Math.min(3600L, 1L << Math.min(attempts, 11));
        String error = failure.getClass().getSimpleName() + ": "
                + String.valueOf(failure.getMessage());
        if (error.length() > 1000) error = error.substring(0, 1000);

        jdbc.update("""
                UPDATE "TransactionalOutbox"
                SET "status" = ?::"OutboxStatus",
                    "attemptCount" = ?,
                    "availableAt" = ?,
                    "deadLetteredAt" = CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END,
                    "leaseOwner" = NULL,
                    "leaseExpiresAt" = NULL,
                    "lastError" = ?,
                    "updatedAt" = CURRENT_TIMESTAMP
                WHERE "id" = ? AND "leaseOwner" = ?
                """,
                deadLetter ? "DEAD_LETTER" : "PENDING",
                attempts,
                Timestamp.from(Instant.now().plusSeconds(delaySeconds)),
                deadLetter,
                error,
                eventId,
                owner);
    }
}
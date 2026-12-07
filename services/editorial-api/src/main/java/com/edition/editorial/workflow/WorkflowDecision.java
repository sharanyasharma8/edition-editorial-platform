package com.edition.editorial.workflow;

/**
 * Proposed state and revision pointers. The persistence service must write the
 * article update, audit event and outbox event in one PostgreSQL transaction.
 */
public record WorkflowDecision(
        ArticleStatus status,
        String approvedRevisionId,
        String scheduledRevisionId,
        String publishedRevisionId,
        String eventType,
        boolean statusChanged) {
}

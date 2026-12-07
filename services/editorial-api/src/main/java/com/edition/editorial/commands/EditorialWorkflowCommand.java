package com.edition.editorial.commands;

import java.time.Instant;

import com.edition.editorial.workflow.EditorialAction;

public record EditorialWorkflowCommand(
        String targetRevisionId,
        long expectedAggregateVersion,
        String idempotencyKey,
        EditorialAction action,
        Instant scheduledAt,
        String note) {
}
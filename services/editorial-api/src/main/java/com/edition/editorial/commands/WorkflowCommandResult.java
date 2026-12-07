package com.edition.editorial.commands;

import com.edition.editorial.workflow.ArticleStatus;

public record WorkflowCommandResult(
        String articleId,
        ArticleStatus status,
        long aggregateVersion,
        String currentRevisionId,
        String approvedRevisionId,
        String scheduledRevisionId,
        String publishedRevisionId,
        String eventType,
        boolean replayed) {
}
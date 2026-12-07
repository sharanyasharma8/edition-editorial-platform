package com.edition.editorial.commands;

import com.edition.editorial.workflow.ArticleStatus;

public record CreateArticleResult(
        String articleId,
        String revisionId,
        int revisionNumber,
        long aggregateVersion,
        ArticleStatus status,
        String contentHash,
        boolean replayed) {
}

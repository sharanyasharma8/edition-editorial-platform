package com.edition.editorial.commands;

import com.edition.editorial.workflow.ArticleStatus;

public record RevisionSaveResult(
        String articleId,
        String revisionId,
        int revisionNumber,
        long aggregateVersion,
        ArticleStatus status,
        String publishedRevisionId,
        String contentHash,
        boolean replayed) {
}

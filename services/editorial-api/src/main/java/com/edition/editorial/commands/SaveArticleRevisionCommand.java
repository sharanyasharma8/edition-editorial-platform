package com.edition.editorial.commands;

public record SaveArticleRevisionCommand(
        String organizationId,
        String publicationId,
        String articleId,
        long expectedAggregateVersion,
        String idempotencyKey,
        ArticleRevisionContent content) {
}

package com.edition.editorial.api;

import com.edition.editorial.commands.ArticleRevisionContent;

public record SaveRevisionRequest(
        long expectedAggregateVersion,
        String idempotencyKey,
        ArticleRevisionContent content) {
}

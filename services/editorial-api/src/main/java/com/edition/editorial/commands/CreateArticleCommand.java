package com.edition.editorial.commands;

public record CreateArticleCommand(
        String idempotencyKey,
        ArticleRevisionContent content) {
}

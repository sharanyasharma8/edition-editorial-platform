package com.edition.editorial.reader;

import java.util.List;

public record PublishedArticlePage(
        List<PublishedArticle> items,
        long publicationEpoch) {
}
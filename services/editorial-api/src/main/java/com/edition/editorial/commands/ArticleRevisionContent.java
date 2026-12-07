package com.edition.editorial.commands;

import java.util.List;
import java.util.Map;

public record ArticleRevisionContent(
        String slug,
        String title,
        String dek,
        String category,
        List<String> tags,
        String body,
        String heroImage,
        String heroAlt,
        String imageCredit,
        List<GalleryImage> galleryImages,
        Map<String, Object> seoMetadata,
        int readMinutes,
        boolean featured) {

    public record GalleryImage(String src, String alt, String credit) {
    }
}

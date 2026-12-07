package com.edition.editorial.reader;

import java.time.Instant;
import java.util.List;

public record PublishedArticle(
        String id,
        String slug,
        String brand,
        String title,
        String dek,
        String category,
        List<String> tags,
        List<GalleryImage> galleryImages,
        String heroImage,
        String heroAlt,
        String imageCredit,
        Author author,
        Instant publishedAt,
        Instant updatedAt,
        int readMinutes,
        boolean featured,
        String status,
        String body) {

    public record Author(
            String name,
            String slug,
            String role,
            String bio,
            String avatar) {
    }

    public record GalleryImage(String src, String alt, String credit) {
    }
}
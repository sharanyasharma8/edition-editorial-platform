package com.edition.editorial.commands;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

@Component
public class EditorialContentValidator {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Pattern HTML_TAG = Pattern.compile("<\\s*/?\\s*[A-Za-z][^>]*>");
    private static final int MAX_BODY_LENGTH = 200_000;

    public void validate(ArticleRevisionContent content) {
        if (content == null) invalid("Revision content is required.");

        required(content.slug(), 140, "A publication slug is required.");
        if (!SLUG.matcher(content.slug()).matches()) {
            invalid("The article slug must contain lowercase letters, numbers and single hyphens.");
        }
        required(content.title(), 200, "A headline is required.");
        required(content.dek(), 500, "A deck is required.");
        required(content.category(), 100, "A section/category is required.");
        required(content.body(), MAX_BODY_LENGTH, "Article body is required and must not exceed 200,000 characters.");
        validateBody(content.body());

        if (content.readMinutes() < 1 || content.readMinutes() > 240) {
            invalid("Read time must be between 1 and 240 minutes.");
        }
        validateImage(content.heroImage(), "A valid HTTPS or local media hero-image reference is required.");
        bounded(content.heroAlt(), 8, 250, "Hero image alt text must be between 8 and 250 characters.");
        bounded(content.imageCredit(), 3, 160, "Hero image credit must be between 3 and 160 characters.");

        List<String> tags = content.tags() == null ? List.of() : content.tags();
        if (tags.size() > 20) invalid("An article may contain at most 20 tags.");
        for (String tag : tags) bounded(tag, 1, 60, "Each tag must contain between 1 and 60 characters.");

        List<ArticleRevisionContent.GalleryImage> gallery =
                content.galleryImages() == null ? List.of() : content.galleryImages();
        if (gallery.size() > 12) invalid("An article may contain at most 12 gallery images.");
        for (ArticleRevisionContent.GalleryImage image : gallery) {
            if (image == null) invalid("Gallery entries cannot be empty.");
            validateImage(image.src(), "Each gallery image needs a valid HTTPS or local media reference.");
            bounded(image.alt(), 8, 250, "Gallery alt text must be between 8 and 250 characters.");
            bounded(image.credit(), 3, 160, "Gallery credit must be between 3 and 160 characters.");
        }

        Map<String, Object> seo = content.seoMetadata() == null ? Map.of() : content.seoMetadata();
        if (seo.size() > 24) invalid("SEO metadata contains too many fields.");
        seo.forEach((key, value) -> {
            bounded(key, 1, 80, "SEO metadata keys must contain between 1 and 80 characters.");
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                invalid("SEO metadata values must be scalar strings, numbers or booleans.");
            }
            if (value instanceof String text && text.length() > 500) {
                invalid("SEO metadata text values must not exceed 500 characters.");
            }
        });
    }

    private void validateBody(String body) {
        if (body.length() > MAX_BODY_LENGTH) {
            invalid("Article body must not exceed 200,000 characters.");
        }
        String normalized = body.replace("\r\n", "\n").trim();
        if (normalized.isEmpty()) invalid("Article body cannot be blank.");
        if (HTML_TAG.matcher(normalized).find()) {
            invalid("Raw HTML is not permitted in the editorial text format.");
        }

        String[] blocks = normalized.split("\\n\\s*\\n+");
        if (blocks.length > 500) invalid("Article body contains too many blocks.");

        for (String rawBlock : blocks) {
            String block = rawBlock.trim();
            if (block.isEmpty()) continue;

            if (block.startsWith("## ")) {
                if (block.substring(3).isBlank() || block.contains("\n")) {
                    invalid("A heading must be a single non-empty line beginning with ##.");
                }
                continue;
            }

            String[] lines = block.split("\\n");
            boolean quote = true;
            for (String line : lines) {
                if (!line.trim().startsWith(">")) {
                    quote = false;
                    break;
                }
            }
            if (quote) {
                String quoteText = String.join(" ", lines)
                        .replaceAll("^\\s*>\\s?", "")
                        .trim();
                if (quoteText.isBlank()) invalid("A pull quote cannot be empty.");
                continue;
            }

            if (block.startsWith(">") || block.startsWith("#")) {
                invalid("Editorial blocks must use ## headings or quote lines prefixed with >.");
            }
        }
    }

    private void validateImage(String value, String message) {
        required(value, 2048, message);
        if (value.startsWith("/api/media/")) {
            if (value.contains("..") || value.contains("\\") || value.contains("%")
                    || value.contains("?") || value.contains("#")) {
                invalid(message);
            }
            return;
        }
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getHost() == null
                    || uri.getUserInfo() != null) {
                invalid(message);
            }
        } catch (IllegalArgumentException exception) {
            invalid(message);
        }
    }

    private void required(String value, int max, String message) {
        bounded(value, 1, max, message);
    }

    private void bounded(String value, int min, int max, String message) {
        if (value == null || value.trim().length() < min || value.length() > max) invalid(message);
    }

    private void invalid(String message) {
        throw new WorkflowRuleViolation(WorkflowErrorCode.INVALID_CONTENT, message);
    }
}

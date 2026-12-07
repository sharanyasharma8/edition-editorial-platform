package com.edition.editorial.commands;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

class EditorialContentValidatorTest {

    private final EditorialContentValidator validator = new EditorialContentValidator();

    @Test
    void acceptsTheDocumentedParagraphHeadingAndPullQuoteFormat() {
        assertThatCode(() -> validator.validate(validContent()))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsRawHtmlAndScriptMarkup() {
        ArticleRevisionContent content = withBody(
                "An opening paragraph.\n\n<script>alert(1)</script>");

        assertInvalid(content);
    }

    @Test
    void rejectsUnsupportedHeadingSyntaxAndEmptyQuotes() {
        assertInvalid(withBody("# Unsupported heading"));
        assertInvalid(withBody(">"));
    }

    @Test
    void rejectsNonHttpsRemoteImagesAndPathTraversal() {
        assertInvalid(withHeroImage("http://images.example.test/image.jpg"));
        assertInvalid(withHeroImage("/api/media/../../secrets"));
        assertInvalid(withHeroImage("/api/media/%2e%2e%2fsecrets"));
        assertInvalid(withHeroImage("javascript:alert(1)"));
    }

    @Test
    void enforcesAltTextCreditsAndBodySizeLimits() {
        assertInvalid(withHeroAlt("cover"));
        assertInvalid(withHeroCredit("x"));
        assertInvalid(withBody("x".repeat(200_001)));
    }

    @Test
    void rejectsExcessiveGalleryAndUnsupportedSeoValues() {
        List<ArticleRevisionContent.GalleryImage> tooManyImages =
                java.util.stream.IntStream.range(0, 13)
                        .mapToObj(i -> new ArticleRevisionContent.GalleryImage(
                                "https://images.example.test/" + i + ".jpg",
                                "A descriptive image alt text " + i,
                                "Photographer " + i))
                        .toList();

        ArticleRevisionContent tooMany = new ArticleRevisionContent(
                "valid-slug", "Headline", "Deck", "Culture",
                List.of(), "Opening paragraph.",
                "https://images.example.test/hero.jpg",
                "A descriptive hero image alt text",
                "Photographer / agency",
                tooManyImages, Map.of(), 1, false);
        assertInvalid(tooMany);

        ArticleRevisionContent badSeo = new ArticleRevisionContent(
                "valid-slug", "Headline", "Deck", "Culture",
                List.of(), "Opening paragraph.",
                "https://images.example.test/hero.jpg",
                "A descriptive hero image alt text",
                "Photographer / agency",
                List.of(), Map.of("untrusted", List.of("nested", "value")), 1, false);
        assertInvalid(badSeo);
    }

    private void assertInvalid(ArticleRevisionContent content) {
        assertThatThrownBy(() -> validator.validate(content))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> org.assertj.core.api.Assertions.assertThat(
                        ((WorkflowRuleViolation) error).getCode())
                        .isEqualTo(WorkflowErrorCode.INVALID_CONTENT));
    }

    private ArticleRevisionContent validContent() {
        return new ArticleRevisionContent(
                "valid-editorial-story",
                "A valid editorial headline",
                "A short deck for the editorial story",
                "Culture",
                List.of("Culture", "Design"),
                "Opening paragraph.\n\n## Materials\n\nA paragraph on materials.\n\n> A considered quotation — Editorial desk",
                "https://images.example.test/hero.jpg",
                "A descriptive photograph of the finished space",
                "Photographer / agency",
                List.of(new ArticleRevisionContent.GalleryImage(
                        "/api/media/gallery-image.jpg",
                        "A close-up detail of the finished space",
                        "Gallery photographer / agency")),
                Map.of("description", "A search description"),
                6,
                true);
    }

    private ArticleRevisionContent withBody(String body) {
        ArticleRevisionContent c = validContent();
        return new ArticleRevisionContent(
                c.slug(), c.title(), c.dek(), c.category(), c.tags(), body,
                c.heroImage(), c.heroAlt(), c.imageCredit(), c.galleryImages(),
                c.seoMetadata(), c.readMinutes(), c.featured());
    }

    private ArticleRevisionContent withHeroImage(String url) {
        ArticleRevisionContent c = validContent();
        return new ArticleRevisionContent(
                c.slug(), c.title(), c.dek(), c.category(), c.tags(), c.body(),
                url, c.heroAlt(), c.imageCredit(), c.galleryImages(),
                c.seoMetadata(), c.readMinutes(), c.featured());
    }

    private ArticleRevisionContent withHeroAlt(String alt) {
        ArticleRevisionContent c = validContent();
        return new ArticleRevisionContent(
                c.slug(), c.title(), c.dek(), c.category(), c.tags(), c.body(),
                c.heroImage(), alt, c.imageCredit(), c.galleryImages(),
                c.seoMetadata(), c.readMinutes(), c.featured());
    }

    private ArticleRevisionContent withHeroCredit(String credit) {
        ArticleRevisionContent c = validContent();
        return new ArticleRevisionContent(
                c.slug(), c.title(), c.dek(), c.category(), c.tags(), c.body(),
                c.heroImage(), c.heroAlt(), credit, c.galleryImages(),
                c.seoMetadata(), c.readMinutes(), c.featured());
    }
}

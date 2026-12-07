package com.edition.editorial.reader;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public, read-only article API. All content comes from the exact immutable
 * publishedRevisionId pointer; current drafts and scheduled revisions are
 * never reader-visible.
 */
@RestController
@RequestMapping("/public/v1/publications/{publicationSlug}/articles")
public class PublicArticleController {

    private final PublishedArticleQueryService queryService;

    public PublicArticleController(PublishedArticleQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping
    public ResponseEntity<PublishedArticlePage> list(
            @PathVariable String publicationSlug,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String tag,
            @RequestParam(required = false, name = "q") String query,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset) {
        if (!queryService.publicationExists(publicationSlug)) {
            return ResponseEntity.notFound().build();
        }
        PublishedArticlePage page = queryService.list(
                publicationSlug, category, tag, query, limit, offset);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(page);
    }

    @GetMapping("/{articleSlug}")
    public ResponseEntity<PublishedArticle> get(
            @PathVariable String publicationSlug,
            @PathVariable String articleSlug) {
        if (!queryService.publicationExists(publicationSlug)) {
            return ResponseEntity.notFound().build();
        }
        PublishedArticle article = queryService.findBySlug(publicationSlug, articleSlug);
        if (article == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(article);
    }
}

package com.edition.editorial.api;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.edition.editorial.commands.CreateArticleCommand;
import com.edition.editorial.commands.CreateArticleCommandService;
import com.edition.editorial.commands.CreateArticleResult;
import com.edition.editorial.commands.VerifiedEditorialActor;
import com.edition.editorial.security.InternalServiceAuthenticationFilter;

/**
 * Private BFF-only create-draft endpoint. The user identity comes from the
 * verified service-token subject; organization and publication membership are
 * resolved by the command service from PostgreSQL.
 */
@RestController
@RequestMapping("/internal/v1/publications/{publicationId}/articles")
public class InternalArticleCommandController {

    private final CreateArticleCommandService commandService;

    public InternalArticleCommandController(CreateArticleCommandService commandService) {
        this.commandService = commandService;
    }

    @PostMapping
    public ResponseEntity<CreateArticleResult> createDraft(
            @PathVariable String publicationId,
            @RequestAttribute(InternalServiceAuthenticationFilter.ACTOR_ATTRIBUTE)
                    VerifiedEditorialActor actor,
            @RequestBody CreateArticleCommand command) {
        CreateArticleResult result = commandService.createDraft(actor, publicationId, command);
        URI location = URI.create(
                "/internal/v1/publications/" + publicationId
                        + "/articles/" + result.articleId()
                        + "/revisions/" + result.revisionId());
        return ResponseEntity.created(location).body(result);
    }
}

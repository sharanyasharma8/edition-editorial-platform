package com.edition.editorial.api;

import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.edition.editorial.commands.ArticleRevisionCommandService;
import com.edition.editorial.commands.RevisionSaveResult;
import com.edition.editorial.commands.SaveArticleRevisionCommand;
import com.edition.editorial.commands.VerifiedEditorialActor;
import com.edition.editorial.security.InternalServiceAuthenticationFilter;
import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

/**
 * Private server-to-server boundary. This controller never accepts a user ID,
 * role or organization ID from the request body. The actor comes from the
 * verified one-time HMAC service token; the organization is loaded from the
 * selected publication in PostgreSQL.
 */
@RestController
@RequestMapping("/internal/v1/publications/{publicationId}/articles/{articleId}/revisions")
public class InternalArticleRevisionController {

    private final JdbcTemplate jdbc;
    private final ArticleRevisionCommandService commandService;

    public InternalArticleRevisionController(
            JdbcTemplate jdbc,
            ArticleRevisionCommandService commandService) {
        this.jdbc = jdbc;
        this.commandService = commandService;
    }

    @PostMapping
    public ResponseEntity<RevisionSaveResult> saveDraftRevision(
            @PathVariable String publicationId,
            @PathVariable String articleId,
            @RequestAttribute(InternalServiceAuthenticationFilter.ACTOR_ATTRIBUTE)
                    VerifiedEditorialActor actor,
            @RequestBody SaveRevisionRequest request,
            HttpServletRequest httpRequest) {
        String organizationId = resolveOrganizationId(publicationId);

        SaveArticleRevisionCommand command = new SaveArticleRevisionCommand(
                organizationId,
                publicationId,
                articleId,
                request.expectedAggregateVersion(),
                request.idempotencyKey(),
                request.content());

        RevisionSaveResult result = commandService.saveDraftRevision(actor, command);
        return ResponseEntity.created(URI.create(
                        "/internal/v1/publications/" + publicationId
                                + "/articles/" + articleId + "/revisions/" + result.revisionId()))
                .header("X-Request-ID", httpRequest.getHeader("X-Request-ID"))
                .body(result);
    }

    private String resolveOrganizationId(String publicationId) {
        try {
            return jdbc.queryForObject("""
                    SELECT "organizationId"
                    FROM "Publication"
                    WHERE "id" = ?
                    """, String.class, publicationId);
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new WorkflowRuleViolation(
                    WorkflowErrorCode.ARTICLE_NOT_FOUND,
                    "The publication does not exist.");
        }
    }
}

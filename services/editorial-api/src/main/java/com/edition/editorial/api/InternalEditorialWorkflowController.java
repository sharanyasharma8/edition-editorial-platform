package com.edition.editorial.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.edition.editorial.commands.EditorialWorkflowCommand;
import com.edition.editorial.commands.EditorialWorkflowCommandService;
import com.edition.editorial.commands.VerifiedEditorialActor;
import com.edition.editorial.commands.WorkflowCommandResult;
import com.edition.editorial.security.InternalServiceAuthenticationFilter;

/**
 * Private server-to-server workflow boundary. The client may select an action
 * and target revision, but cannot select the actor, role or organization.
 * All authority is derived from the verified service-token subject and the
 * active PostgreSQL membership/assignment records.
 */
@RestController
@RequestMapping("/internal/v1/publications/{publicationId}/articles/{articleId}/workflow")
public class InternalEditorialWorkflowController {

    private final EditorialWorkflowCommandService commandService;

    public InternalEditorialWorkflowController(EditorialWorkflowCommandService commandService) {
        this.commandService = commandService;
    }

    @PostMapping
    public ResponseEntity<WorkflowCommandResult> execute(
            @PathVariable String publicationId,
            @PathVariable String articleId,
            @RequestAttribute(InternalServiceAuthenticationFilter.ACTOR_ATTRIBUTE)
                    VerifiedEditorialActor actor,
            @RequestBody EditorialWorkflowCommand command) {
        WorkflowCommandResult result = commandService.execute(
                actor, publicationId, articleId, command);
        return ResponseEntity.ok(result);
    }
}
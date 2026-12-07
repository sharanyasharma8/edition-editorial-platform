package com.edition.editorial.api;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.edition.editorial.workflow.WorkflowErrorCode;
import com.edition.editorial.workflow.WorkflowRuleViolation;

@RestControllerAdvice
public class EditorialApiExceptionHandler {

    @ExceptionHandler(WorkflowRuleViolation.class)
    public ResponseEntity<ApiErrorResponse> handleWorkflowViolation(
            WorkflowRuleViolation exception,
            HttpServletRequest request) {
        return ResponseEntity.status(statusFor(exception.getCode()))
                .body(new ApiErrorResponse(
                        exception.getCode().name(),
                        exception.getMessage(),
                        request.getHeader("X-Request-ID")));
    }

    private HttpStatus statusFor(WorkflowErrorCode code) {
        return switch (code) {
            case MEMBERSHIP_REQUIRED, OWNERSHIP_REQUIRED, PERMISSION_DENIED ->
                    HttpStatus.FORBIDDEN;
            case ARTICLE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_REUSED, INVALID_TRANSITION,
                    REVISION_MISMATCH, REVISION_NOT_APPROVED ->
                    HttpStatus.CONFLICT;
            case CURRENT_REVISION_REQUIRED, TIME_ZONE_NOT_CONFIRMED, INVALID_TIME_ZONE,
                    NONEXISTENT_LOCAL_TIME, AMBIGUOUS_LOCAL_TIME, INVALID_SELECTED_OFFSET,
                    INVALID_CONTENT, SCHEDULE_TIME_REQUIRED, SCHEDULE_TIME_NOT_FUTURE,
                    SCHEDULE_NOT_DUE ->
                    HttpStatus.UNPROCESSABLE_ENTITY;
            case DATABASE_INVARIANT -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }
}

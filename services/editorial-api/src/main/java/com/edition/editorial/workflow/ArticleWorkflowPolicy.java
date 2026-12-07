package com.edition.editorial.workflow;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Objects;

public final class ArticleWorkflowPolicy {

    public WorkflowDecision decide(WorkflowContext context, EditorialAction action) {
        Objects.requireNonNull(context, "context is required");
        Objects.requireNonNull(action, "action is required");
        Objects.requireNonNull(context.status(), "current article status is required");

        if (action == EditorialAction.PUBLISH_SCHEDULED) {
            requireScheduler(context);
            return publishScheduled(context);
        }

        requireActiveMember(context);
        requireRole(context);

        if (context.publicationRole() == PublicationRole.AUTHOR && !context.articleOwner()) {
            throw violation(WorkflowErrorCode.OWNERSHIP_REQUIRED,
                    "Authors may only change stories assigned to their account.");
        }

        if (context.publicationRole() == PublicationRole.AUTHOR
                && action != EditorialAction.SUBMIT_FOR_REVIEW) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "This action requires an editor or administrator in the publication.");
        }

        return switch (action) {
            case SUBMIT_FOR_REVIEW -> submitForReview(context);
            case REQUEST_CHANGES -> requestChanges(context);
            case APPROVE_REVISION -> approveRevision(context);
            case REJECT_REVISION -> rejectRevision(context);
            case PUBLISH_NOW -> publishNow(context);
            case SCHEDULE -> schedule(context);
            case CANCEL_SCHEDULE -> cancelSchedule(context);
            case UNPUBLISH -> unpublish(context);
            case ARCHIVE -> archive(context);
            case RESTORE -> restore(context);
            case PUBLISH_SCHEDULED -> throw new IllegalStateException("Handled above.");
        };
    }

    private WorkflowDecision submitForReview(WorkflowContext context) {
        requireStatus(context, ArticleStatus.DRAFT);
        requireCurrentTarget(context);
        return decision(context, ArticleStatus.REVIEW,
                context.approvedRevisionId(), context.scheduledRevisionId(),
                context.publishedRevisionId(), "article.review-submitted");
    }

    private WorkflowDecision requestChanges(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.REVIEW);
        requireCurrentTarget(context);

        String approved = Objects.equals(
                context.approvedRevisionId(), context.targetRevisionId())
                ? null : context.approvedRevisionId();

        return decision(context, ArticleStatus.DRAFT,
                approved, null, context.publishedRevisionId(),
                "article.changes-requested");
    }

    private WorkflowDecision approveRevision(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.REVIEW);
        requireCurrentTarget(context);

        return decision(context, ArticleStatus.REVIEW,
                context.targetRevisionId(), context.scheduledRevisionId(),
                context.publishedRevisionId(), "article.revision-approved");
    }

    private WorkflowDecision rejectRevision(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.REVIEW);
        requireCurrentTarget(context);

        String approved = Objects.equals(
                context.approvedRevisionId(), context.targetRevisionId())
                ? null : context.approvedRevisionId();

        return decision(context, ArticleStatus.DRAFT,
                approved, null, context.publishedRevisionId(),
                "article.revision-rejected");
    }

    private WorkflowDecision publishNow(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.REVIEW);
        requireApprovedCurrentRevision(context);

        return decision(context, ArticleStatus.PUBLISHED,
                context.approvedRevisionId(), null,
                context.approvedRevisionId(), "article.published");
    }

    private WorkflowDecision schedule(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.REVIEW);
        requireApprovedCurrentRevision(context);
        requireConfirmedTimeZone(context);

        if (context.scheduledAt() == null) {
            throw violation(WorkflowErrorCode.SCHEDULE_TIME_REQUIRED,
                    "A publication instant is required.");
        }
        if (context.now() == null || !context.scheduledAt().isAfter(context.now())) {
            throw violation(WorkflowErrorCode.SCHEDULE_TIME_NOT_FUTURE,
                    "The scheduled publication instant must be in the future.");
        }

        return decision(context, ArticleStatus.SCHEDULED,
                context.approvedRevisionId(), context.approvedRevisionId(),
                context.publishedRevisionId(), "article.scheduled");
    }

    private WorkflowDecision cancelSchedule(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.SCHEDULED);
        return decision(context, ArticleStatus.DRAFT,
                context.approvedRevisionId(), null,
                context.publishedRevisionId(), "article.schedule-cancelled");
    }

    private WorkflowDecision publishScheduled(WorkflowContext context) {
        requireStatus(context, ArticleStatus.SCHEDULED);

        String scheduledRevision = context.scheduledRevisionId();
        if (isBlank(scheduledRevision)
                || !Objects.equals(scheduledRevision, context.currentRevisionId())
                || !Objects.equals(scheduledRevision, context.approvedRevisionId())) {
            throw violation(WorkflowErrorCode.REVISION_MISMATCH,
                    "The scheduled job must publish the exact current approved revision.");
        }
        if (context.scheduledAt() == null || context.now() == null) {
            throw violation(WorkflowErrorCode.SCHEDULE_TIME_REQUIRED,
                    "The scheduled publication instant is missing.");
        }
        if (context.now().isBefore(context.scheduledAt())) {
            throw violation(WorkflowErrorCode.SCHEDULE_NOT_DUE,
                    "The scheduled publication is not due yet.");
        }

        return decision(context, ArticleStatus.PUBLISHED,
                context.approvedRevisionId(), null,
                scheduledRevision, "article.scheduled-publication-completed");
    }

    private WorkflowDecision unpublish(WorkflowContext context) {
        requireEditor(context);
        if (context.status() == ArticleStatus.ARCHIVED || isBlank(context.publishedRevisionId())) {
            throw invalidTransition("Only a currently published article can be unpublished.");
        }

        return decision(context, ArticleStatus.DRAFT,
                context.approvedRevisionId(), null, null, "article.unpublished");
    }

    private WorkflowDecision archive(WorkflowContext context) {
        requireEditor(context);
        if (context.status() == ArticleStatus.ARCHIVED) {
            throw invalidTransition("The article is already archived.");
        }

        return decision(context, ArticleStatus.ARCHIVED,
                context.approvedRevisionId(), null, null, "article.archived");
    }

    private WorkflowDecision restore(WorkflowContext context) {
        requireEditor(context);
        requireStatus(context, ArticleStatus.ARCHIVED);

        // Restoration returns the story to an unpublished draft. A new review and
        // approval are required before any revision can become public again.
        return decision(context, ArticleStatus.DRAFT, null, null, null, "article.restored");
    }

    private void requireConfirmedTimeZone(WorkflowContext context) {
        if (!context.publicationTimeZoneConfirmed()) {
            throw violation(WorkflowErrorCode.TIME_ZONE_NOT_CONFIRMED,
                    "An authorized editor must confirm the publication's IANA timezone before scheduling.");
        }
        if (isBlank(context.publicationTimeZone())) {
            throw violation(WorkflowErrorCode.INVALID_TIME_ZONE,
                    "A valid publication IANA timezone is required.");
        }
        try {
            ZoneId.of(context.publicationTimeZone());
        } catch (DateTimeException exception) {
            throw violation(WorkflowErrorCode.INVALID_TIME_ZONE,
                    "The publication timezone is not a recognized IANA timezone.");
        }
    }

    private void requireApprovedCurrentRevision(WorkflowContext context) {
        requireCurrentTarget(context);
        if (isBlank(context.approvedRevisionId())
                || !Objects.equals(context.currentRevisionId(), context.approvedRevisionId())
                || !Objects.equals(context.targetRevisionId(), context.approvedRevisionId())) {
            throw violation(WorkflowErrorCode.REVISION_NOT_APPROVED,
                    "Publishing requires the exact current revision to have an approval decision.");
        }
    }

    private void requireCurrentTarget(WorkflowContext context) {
        if (isBlank(context.currentRevisionId())) {
            throw violation(WorkflowErrorCode.CURRENT_REVISION_REQUIRED,
                    "The article has no current immutable revision.");
        }
        if (isBlank(context.targetRevisionId())
                || !Objects.equals(context.currentRevisionId(), context.targetRevisionId())) {
            throw violation(WorkflowErrorCode.REVISION_MISMATCH,
                    "The command must target the exact current article revision.");
        }
    }

    private void requireActiveMember(WorkflowContext context) {
        if (!context.activePublicationMembership()) {
            throw violation(WorkflowErrorCode.MEMBERSHIP_REQUIRED,
                    "An active membership in this publication is required.");
        }
    }

    private void requireRole(WorkflowContext context) {
        if (context.publicationRole() == null) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "The publication membership has no assigned role.");
        }
    }

    private void requireEditor(WorkflowContext context) {
        if (context.publicationRole() != PublicationRole.EDITOR
                && context.publicationRole() != PublicationRole.ADMIN) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "This action requires an editor or administrator in the publication.");
        }
    }

    private void requireScheduler(WorkflowContext context) {
        if (!context.schedulerIdentity()) {
            throw violation(WorkflowErrorCode.PERMISSION_DENIED,
                    "Scheduled publication can only be completed by the trusted scheduler.");
        }
    }

    private void requireStatus(WorkflowContext context, ArticleStatus expected) {
        if (context.status() != expected) {
            throw invalidTransition("The requested action is not valid from status " + context.status() + ".");
        }
    }

    private WorkflowDecision decision(
            WorkflowContext context,
            ArticleStatus status,
            String approvedRevision,
            String scheduledRevision,
            String publishedRevision,
            String eventType) {
        return new WorkflowDecision(
                status,
                approvedRevision,
                scheduledRevision,
                publishedRevision,
                eventType,
                context.status() != status);
    }

    private WorkflowRuleViolation invalidTransition(String message) {
        return violation(WorkflowErrorCode.INVALID_TRANSITION, message);
    }

    private WorkflowRuleViolation violation(WorkflowErrorCode code, String message) {
        return new WorkflowRuleViolation(code, message);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

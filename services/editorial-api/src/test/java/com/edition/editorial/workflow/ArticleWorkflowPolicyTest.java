package com.edition.editorial.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class ArticleWorkflowPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Instant FUTURE = Instant.parse("2026-12-31T12:30:00Z");
    private static final ArticleWorkflowPolicy POLICY = new ArticleWorkflowPolicy();

    @Test
    void authorCanSubmitOnlyAnOwnedCurrentDraftRevisionForReview() {
        WorkflowDecision decision = POLICY.decide(
                context(ArticleStatus.DRAFT, "rev-2", "rev-1", null, null,
                        "rev-2", true, true, PublicationRole.AUTHOR, false,
                        "Europe/London", true, null),
                EditorialAction.SUBMIT_FOR_REVIEW);

        assertThat(decision.status()).isEqualTo(ArticleStatus.REVIEW);
        assertThat(decision.approvedRevisionId()).isEqualTo("rev-1");
        assertThat(decision.eventType()).isEqualTo("article.review-submitted");
        assertThat(decision.statusChanged()).isTrue();
    }

    @Test
    void authorCannotChangeAnotherContributorsArticle() {
        assertViolation(
                context(ArticleStatus.DRAFT, "rev-1", null, null, null,
                        "rev-1", true, false, PublicationRole.AUTHOR, false,
                        "UTC", true, null),
                EditorialAction.SUBMIT_FOR_REVIEW,
                WorkflowErrorCode.OWNERSHIP_REQUIRED);
    }

    @Test
    void inactivePublicationMembershipCannotSubmitAStory() {
        assertViolation(
                context(ArticleStatus.DRAFT, "rev-1", null, null, null,
                        "rev-1", false, true, PublicationRole.AUTHOR, false,
                        "UTC", true, null),
                EditorialAction.SUBMIT_FOR_REVIEW,
                WorkflowErrorCode.MEMBERSHIP_REQUIRED);
    }

    @Test
    void authorCannotPublishEvenWhenTheRevisionHasAnApprovalPointer() {
        assertViolation(
                context(ArticleStatus.REVIEW, "rev-2", "rev-2", null, null,
                        "rev-2", true, true, PublicationRole.AUTHOR, false,
                        "UTC", true, null),
                EditorialAction.PUBLISH_NOW,
                WorkflowErrorCode.PERMISSION_DENIED);
    }

    @Test
    void editorApprovalTargetsTheExactCurrentRevisionWithoutChangingLiveContent() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-1", null, "rev-1",
                        "rev-2", null),
                EditorialAction.APPROVE_REVISION);

        assertThat(decision.status()).isEqualTo(ArticleStatus.REVIEW);
        assertThat(decision.approvedRevisionId()).isEqualTo("rev-2");
        assertThat(decision.publishedRevisionId()).isEqualTo("rev-1");
        assertThat(decision.eventType()).isEqualTo("article.revision-approved");
        assertThat(decision.statusChanged()).isFalse();
    }

    @Test
    void editorCannotApproveAStaleRevisionId() {
        assertViolation(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-1", null, "rev-1",
                        "rev-1", null),
                EditorialAction.APPROVE_REVISION,
                WorkflowErrorCode.REVISION_MISMATCH);
    }

    @Test
    void publishingRequiresTheExactCurrentRevisionToBeApproved() {
        assertViolation(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-1", null, "rev-1",
                        "rev-2", null),
                EditorialAction.PUBLISH_NOW,
                WorkflowErrorCode.REVISION_NOT_APPROVED);
    }

    @Test
    void publishNowMovesThePublicPointerOnlyToTheApprovedRevision() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-2", null, "rev-1",
                        "rev-2", null),
                EditorialAction.PUBLISH_NOW);

        assertThat(decision.status()).isEqualTo(ArticleStatus.PUBLISHED);
        assertThat(decision.publishedRevisionId()).isEqualTo("rev-2");
        assertThat(decision.scheduledRevisionId()).isNull();
        assertThat(decision.eventType()).isEqualTo("article.published");
    }

    @Test
    void schedulingRequiresAConfirmedPublicationTimezone() {
        assertViolation(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-2", null, "rev-1",
                        "rev-2", FUTURE, "Europe/London", false),
                EditorialAction.SCHEDULE,
                WorkflowErrorCode.TIME_ZONE_NOT_CONFIRMED);
    }

    @Test
    void schedulingRejectsAnUnknownTimezone() {
        assertViolation(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-2", null, "rev-1",
                        "rev-2", FUTURE, "Mars/Olympus", true),
                EditorialAction.SCHEDULE,
                WorkflowErrorCode.INVALID_TIME_ZONE);
    }

    @Test
    void schedulingRequiresAConfirmedExactRevisionAndFutureUtcInstant() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-2", null, "rev-1",
                        "rev-2", FUTURE, "Europe/London", true),
                EditorialAction.SCHEDULE);

        assertThat(decision.status()).isEqualTo(ArticleStatus.SCHEDULED);
        assertThat(decision.scheduledRevisionId()).isEqualTo("rev-2");
        assertThat(decision.publishedRevisionId()).isEqualTo("rev-1");
        assertThat(decision.eventType()).isEqualTo("article.scheduled");
    }

    @Test
    void scheduledPublicationCannotRunBeforeItsInstant() {
        WorkflowContext context = context(
                ArticleStatus.SCHEDULED, "rev-2", "rev-2", "rev-2", "rev-1",
                null, false, false, null, true, "Europe/London", true, FUTURE);

        assertViolation(context, EditorialAction.PUBLISH_SCHEDULED,
                WorkflowErrorCode.SCHEDULE_NOT_DUE);
    }

    @Test
    void onlyTheTrustedSchedulerCanCompleteADueScheduledPublication() {
        WorkflowContext context = context(
                ArticleStatus.SCHEDULED, "rev-2", "rev-2", "rev-2", "rev-1",
                null, false, false, null, true, "Europe/London", true, NOW);

        WorkflowDecision decision = POLICY.decide(context, EditorialAction.PUBLISH_SCHEDULED);

        assertThat(decision.status()).isEqualTo(ArticleStatus.PUBLISHED);
        assertThat(decision.publishedRevisionId()).isEqualTo("rev-2");
        assertThat(decision.scheduledRevisionId()).isNull();
    }

    @Test
    void aBrowserEditorCannotPretendToBeTheScheduledWorker() {
        assertViolation(
                editorContext(ArticleStatus.SCHEDULED, "rev-2", "rev-2", "rev-2",
                        "rev-1", "rev-2", NOW),
                EditorialAction.PUBLISH_SCHEDULED,
                WorkflowErrorCode.PERMISSION_DENIED);
    }

    @Test
    void requestingChangesKeepsThePreviouslyPublishedRevisionLive() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-1", null, "rev-1",
                        "rev-2", null),
                EditorialAction.REQUEST_CHANGES);

        assertThat(decision.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(decision.approvedRevisionId()).isEqualTo("rev-1");
        assertThat(decision.publishedRevisionId()).isEqualTo("rev-1");
    }

    @Test
    void unpublishingClearsThePublicPointerWithoutDeletingRevisionHistory() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.REVIEW, "rev-2", "rev-1", null, "rev-1",
                        "rev-2", null),
                EditorialAction.UNPUBLISH);

        assertThat(decision.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(decision.publishedRevisionId()).isNull();
        assertThat(decision.approvedRevisionId()).isEqualTo("rev-1");
    }

    @Test
    void archivingRemovesThePublicPointerAndPendingSchedule() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.SCHEDULED, "rev-2", "rev-2", "rev-2",
                        "rev-1", "rev-2", FUTURE),
                EditorialAction.ARCHIVE);

        assertThat(decision.status()).isEqualTo(ArticleStatus.ARCHIVED);
        assertThat(decision.publishedRevisionId()).isNull();
        assertThat(decision.scheduledRevisionId()).isNull();
    }

    @Test
    void restoringAnArchivedStoryReturnsItToAnUnpublishedUnapprovedDraft() {
        WorkflowDecision decision = POLICY.decide(
                editorContext(ArticleStatus.ARCHIVED, "rev-2", "rev-2", null,
                        "rev-2", null, null),
                EditorialAction.RESTORE);

        assertThat(decision.status()).isEqualTo(ArticleStatus.DRAFT);
        assertThat(decision.approvedRevisionId()).isNull();
        assertThat(decision.publishedRevisionId()).isNull();
    }

    private static WorkflowContext editorContext(
            ArticleStatus status,
            String current,
            String approved,
            String scheduled,
            String published,
            String target,
            Instant scheduledAt) {
        return editorContext(status, current, approved, scheduled, published, target,
                scheduledAt, "Europe/London", true);
    }

    private static WorkflowContext editorContext(
            ArticleStatus status,
            String current,
            String approved,
            String scheduled,
            String published,
            String target,
            Instant scheduledAt,
            String timeZone,
            boolean timeZoneConfirmed) {
        return context(status, current, approved, scheduled, published, target,
                true, false, PublicationRole.EDITOR, false, timeZone,
                timeZoneConfirmed, scheduledAt);
    }

    private static WorkflowContext context(
            ArticleStatus status,
            String current,
            String approved,
            String scheduled,
            String published,
            String target,
            boolean activeMembership,
            boolean articleOwner,
            PublicationRole role,
            boolean schedulerIdentity,
            String timeZone,
            boolean timeZoneConfirmed,
            Instant scheduledAt) {
        return new WorkflowContext(status, current, approved, scheduled, published,
                target, activeMembership, articleOwner, role, schedulerIdentity,
                timeZone, timeZoneConfirmed, scheduledAt, NOW);
    }

    private static void assertViolation(
            WorkflowContext context,
            EditorialAction action,
            WorkflowErrorCode expectedCode) {
        assertThatThrownBy(() -> POLICY.decide(context, action))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode()).isEqualTo(expectedCode));
    }
}

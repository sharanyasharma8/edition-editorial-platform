package com.edition.editorial.workflow;

import java.time.Instant;

/**
 * Input snapshot for a pure workflow decision. Membership and ownership values
 * must come from trusted database lookups, never from request fields.
 */
public record WorkflowContext(
        ArticleStatus status,
        String currentRevisionId,
        String approvedRevisionId,
        String scheduledRevisionId,
        String publishedRevisionId,
        String targetRevisionId,
        boolean activePublicationMembership,
        boolean articleOwner,
        PublicationRole publicationRole,
        boolean schedulerIdentity,
        String publicationTimeZone,
        boolean publicationTimeZoneConfirmed,
        Instant scheduledAt,
        Instant now) {
}

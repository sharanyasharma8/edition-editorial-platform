package com.edition.editorial.workflow;

/** Stable machine-readable codes; clients must not parse exception messages. */
public enum WorkflowErrorCode {
    MEMBERSHIP_REQUIRED,
    OWNERSHIP_REQUIRED,
    PERMISSION_DENIED,
    INVALID_TRANSITION,
    CURRENT_REVISION_REQUIRED,
    REVISION_MISMATCH,
    REVISION_NOT_APPROVED,
    TIME_ZONE_NOT_CONFIRMED,
    INVALID_TIME_ZONE,
    SCHEDULE_TIME_REQUIRED,
    SCHEDULE_TIME_NOT_FUTURE,
    SCHEDULE_NOT_DUE
}

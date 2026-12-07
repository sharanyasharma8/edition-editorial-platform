package com.edition.editorial.workflow;

/**
 * Workflow state of the current working revision. Public delivery is determined
 * by the explicit publishedRevisionId pointer, not by this status alone.
 */
public enum ArticleStatus {
    DRAFT,
    REVIEW,
    SCHEDULED,
    PUBLISHED,
    ARCHIVED
}

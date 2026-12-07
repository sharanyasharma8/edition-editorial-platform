package com.edition.editorial.workflow;

public final class WorkflowRuleViolation extends RuntimeException {

    private final WorkflowErrorCode code;

    public WorkflowRuleViolation(WorkflowErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public WorkflowErrorCode getCode() {
        return code;
    }
}

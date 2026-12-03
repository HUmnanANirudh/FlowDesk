package com.flowdesk.main.domain;

/** Approval state machine: SUBMITTED -> APPROVED | REJECTED. Both end states are terminal. */
public enum RequestStatus {
    SUBMITTED, APPROVED, REJECTED;

    public boolean canTransitionTo(RequestStatus target) {
        return this == SUBMITTED && (target == APPROVED || target == REJECTED);
    }
}

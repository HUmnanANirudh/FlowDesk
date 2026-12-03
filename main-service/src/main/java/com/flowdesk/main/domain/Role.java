package com.flowdesk.main.domain;

public enum Role {
    EMPLOYEE, MANAGER, ADMIN;

    /** Managers and admins may decide requests and see every request in their tenant. */
    public boolean canReview() {
        return this == MANAGER || this == ADMIN;
    }
}

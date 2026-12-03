package com.flowdesk.main.domain;

public enum OutboxStatus {
    /** Waiting to be delivered (or to be retried). */
    PENDING,
    /** The notification service acknowledged it. */
    SENT,
    /** Gave up after the maximum number of attempts (dead letter); needs a human. */
    FAILED
}

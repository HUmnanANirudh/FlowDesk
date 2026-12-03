package com.flowdesk.main.notification;

import com.flowdesk.main.domain.RequestStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends a notification once a status change is durably committed. It runs
 * asynchronously so a slow or unavailable notification service can never slow
 * down or fail the approval itself — notifications are best-effort.
 */
@Component
public class NotificationListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);

    private final NotificationClient client;

    public NotificationListener(NotificationClient client) {
        this.client = client;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RequestStatusChanged event) {
        try {
            String subject = subjectFor(event);
            String body = bodyFor(event);
            client.send(event.tenantId(), event.requesterEmail(), subject, body, event.requestId());
        } catch (RuntimeException e) {
            log.warn("Could not send notification for request {}", event.requestId(), e);
        }
    }

    private static String subjectFor(RequestStatusChanged e) {
        return switch (e.status()) {
            case SUBMITTED -> "Request submitted: " + e.requestTitle();
            case APPROVED -> "Request approved: " + e.requestTitle();
            case REJECTED -> "Request rejected: " + e.requestTitle();
        };
    }

    private static String bodyFor(RequestStatusChanged e) {
        String base = e.status() == RequestStatus.SUBMITTED
                ? "Your request \"" + e.requestTitle() + "\" was submitted and awaits review."
                : "Your request \"" + e.requestTitle() + "\" was " + e.status().name().toLowerCase() + ".";
        return e.comment() == null || e.comment().isBlank() ? base : base + " Comment: " + e.comment();
    }
}

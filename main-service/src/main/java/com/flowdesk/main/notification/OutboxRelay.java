package com.flowdesk.main.notification;

import com.flowdesk.main.domain.OutboxNotification;
import com.flowdesk.main.domain.OutboxStatus;
import com.flowdesk.main.repo.OutboxNotificationRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Background worker that delivers outbox rows over gRPC. Delivery is <b>at-least-once</b>: a crash
 * after the gRPC call but before the row is marked SENT causes a re-send, which the notification
 * service de-duplicates using the row id as idempotency key. Failed attempts are retried with
 * exponential backoff and parked as FAILED after {@code maxAttempts}.
 */
@Component
@ConditionalOnProperty(name = "notification.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxNotificationRepository outbox;
    private final NotificationClient client;
    private final OutboxProperties props;
    private final TransactionTemplate tx;

    public OutboxRelay(OutboxNotificationRepository outbox, NotificationClient client,
                       OutboxProperties props, TransactionTemplate tx) {
        this.outbox = outbox;
        this.client = client;
        this.props = props;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${notification.outbox.poll-interval:1s}")
    public void poll() {
        try {
            processDue();
        } catch (RuntimeException e) { // never let the scheduler thread die
            log.warn("Outbox relay run failed", e);
        }
    }

    /** Delivers one batch of due notifications; returns how many were attempted. */
    public int processDue() {
        Integer attempted = tx.execute(status -> {
            var due = outbox.findDue(OutboxStatus.PENDING, Instant.now(), PageRequest.of(0, props.batchSize()));
            due.forEach(this::deliver);
            return due.size();
        });
        return attempted == null ? 0 : attempted;
    }

    private void deliver(OutboxNotification n) {
        boolean accepted;
        String error = "notification service did not accept the notification";
        try {
            accepted = client.send(n.getTenantId(), n.getRecipient(), n.getSubject(), n.getBody(),
                    n.getRequestId(), n.getId());
        } catch (RuntimeException e) {
            accepted = false;
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        if (accepted) {
            n.markSent();
            return;
        }
        n.markFailedAttempt(truncate(error), Instant.now().plus(props.backoffAfter(n.getAttempts() + 1)),
                props.maxAttempts());
        if (n.getStatus() == OutboxStatus.FAILED) {
            log.error("Notification {} for request {} permanently failed after {} attempts",
                    n.getId(), n.getRequestId(), n.getAttempts());
        } else {
            log.warn("Notification {} failed (attempt {}/{}), retrying at {}", n.getId(), n.getAttempts(),
                    props.maxAttempts(), n.getNextAttemptAt());
        }
    }

    private static String truncate(String s) {
        return s.length() > 500 ? s.substring(0, 500) : s;
    }
}

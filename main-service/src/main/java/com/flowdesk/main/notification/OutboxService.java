package com.flowdesk.main.notification;

import com.flowdesk.main.domain.ApprovalRequest;
import com.flowdesk.main.domain.OutboxNotification;
import com.flowdesk.main.domain.RequestStatus;
import com.flowdesk.main.repo.OutboxNotificationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes notifications to the outbox. {@link Propagation#MANDATORY} guarantees it only ever runs
 * inside the business transaction, so the notification and the status change commit (or roll back)
 * together — nothing is lost if the process dies right after commit.
 */
@Service
public class OutboxService {

    private final OutboxNotificationRepository outbox;

    public OutboxService(OutboxNotificationRepository outbox) {
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxNotification enqueueStatusChange(ApprovalRequest request, String requesterEmail, String comment) {
        String title = request.getTitle();
        RequestStatus status = request.getStatus();
        String subject = switch (status) {
            case SUBMITTED -> "Request submitted: " + title;
            case APPROVED -> "Request approved: " + title;
            case REJECTED -> "Request rejected: " + title;
        };
        String body = status == RequestStatus.SUBMITTED
                ? "Your request \"" + title + "\" was submitted and awaits review."
                : "Your request \"" + title + "\" was " + status.name().toLowerCase() + ".";
        if (comment != null && !comment.isBlank()) {
            body += " Comment: " + comment;
        }
        return outbox.save(new OutboxNotification(request.getTenantId(), request.getId(),
                requesterEmail, subject, body));
    }
}

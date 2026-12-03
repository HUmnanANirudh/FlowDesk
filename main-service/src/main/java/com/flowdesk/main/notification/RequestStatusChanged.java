package com.flowdesk.main.notification;

import com.flowdesk.main.domain.RequestStatus;
import java.util.UUID;

/** Published inside the business transaction; delivered to the notification service only after commit. */
public record RequestStatusChanged(UUID tenantId, UUID requestId, String requesterEmail,
                                   String requestTitle, RequestStatus status, String comment) {
}

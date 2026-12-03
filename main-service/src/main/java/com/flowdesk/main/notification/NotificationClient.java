package com.flowdesk.main.notification;

import java.util.UUID;

public interface NotificationClient {

    /** @return true if the notification service accepted the notification */
    boolean send(UUID tenantId, String recipient, String subject, String body, UUID requestId);
}

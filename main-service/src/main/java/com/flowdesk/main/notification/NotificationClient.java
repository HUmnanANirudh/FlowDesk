package com.flowdesk.main.notification;

import java.util.UUID;

public interface NotificationClient {

    /**
     * @param idempotencyKey stable per logical notification; retries reuse it so the receiver can de-duplicate
     * @return true if the notification service accepted the notification
     */
    boolean send(UUID tenantId, String recipient, String subject, String body, UUID requestId, UUID idempotencyKey);
}

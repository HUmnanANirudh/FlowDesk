package com.flowdesk.main.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A notification that must be delivered. Its id doubles as the gRPC idempotency key. */
@Entity
@Table(name = "outbox_notifications")
public class OutboxNotification {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "request_id", nullable = false, updatable = false)
    private UUID requestId;

    @Column(nullable = false, updatable = false)
    private String recipient;

    @Column(nullable = false, updatable = false)
    private String subject;

    @Column(nullable = false, updatable = false)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OutboxStatus status = OutboxStatus.PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = Instant.now();

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "sent_at")
    private Instant sentAt;

    protected OutboxNotification() {
    }

    public OutboxNotification(UUID tenantId, UUID requestId, String recipient, String subject, String body) {
        this.tenantId = tenantId;
        this.requestId = requestId;
        this.recipient = recipient;
        this.subject = subject;
        this.body = body;
    }

    public void markSent() {
        this.status = OutboxStatus.SENT;
        this.attempts++;
        this.sentAt = Instant.now();
        this.lastError = null;
    }

    /** Records a failed attempt; schedules a retry, or gives up once {@code maxAttempts} is reached. */
    public void markFailedAttempt(String error, Instant retryAt, int maxAttempts) {
        this.attempts++;
        this.lastError = error;
        if (attempts >= maxAttempts) {
            this.status = OutboxStatus.FAILED;
        } else {
            this.nextAttemptAt = retryAt;
        }
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getRequestId() { return requestId; }
    public String getRecipient() { return recipient; }
    public String getSubject() { return subject; }
    public String getBody() { return body; }
    public OutboxStatus getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSentAt() { return sentAt; }
}

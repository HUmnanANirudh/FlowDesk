package com.flowdesk.main.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "approval_requests")
public class ApprovalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "requester_id", nullable = false, updatable = false)
    private UUID requesterId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private RequestType type;

    @Column(nullable = false)
    private String title;

    private String description;

    private BigDecimal amount;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RequestStatus status = RequestStatus.SUBMITTED;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_comment")
    private String decisionComment;

    /** Optimistic lock: two managers deciding the same request concurrently -> one loses with 409. */
    @Version
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected ApprovalRequest() {
    }

    public ApprovalRequest(UUID tenantId, UUID requesterId, RequestType type, String title,
                           String description, BigDecimal amount, LocalDate startDate, LocalDate endDate) {
        this.tenantId = tenantId;
        this.requesterId = requesterId;
        this.type = type;
        this.title = title;
        this.description = description;
        this.amount = amount;
        this.startDate = startDate;
        this.endDate = endDate;
    }

    /** Applies a decision. Caller must have checked {@link RequestStatus#canTransitionTo}. */
    public void decide(RequestStatus newStatus, UUID deciderId, String comment) {
        if (!status.canTransitionTo(newStatus)) {
            throw new IllegalStateException("Illegal transition " + status + " -> " + newStatus);
        }
        this.status = newStatus;
        this.decidedBy = deciderId;
        this.decisionComment = comment;
        this.decidedAt = Instant.now();
        this.updatedAt = this.decidedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getRequesterId() { return requesterId; }
    public RequestType getType() { return type; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public RequestStatus getStatus() { return status; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionComment() { return decisionComment; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}

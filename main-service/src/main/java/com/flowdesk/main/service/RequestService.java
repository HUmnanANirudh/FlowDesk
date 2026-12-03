package com.flowdesk.main.service;

import com.flowdesk.main.domain.ApprovalRequest;
import com.flowdesk.main.domain.AuditLog;
import com.flowdesk.main.domain.RequestStatus;
import com.flowdesk.main.domain.RequestType;
import com.flowdesk.main.notification.RequestStatusChanged;
import com.flowdesk.main.repo.ApprovalRequestRepository;
import com.flowdesk.main.repo.AuditLogRepository;
import com.flowdesk.main.repo.UserRepository;
import com.flowdesk.main.security.CurrentUser;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The approval workflow. Every method takes the {@link CurrentUser} (built from the JWT) and
 * scopes all data access by its tenant id — a request id from another tenant is simply "not found".
 */
@Service
public class RequestService {

    private final ApprovalRequestRepository requests;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final ApplicationEventPublisher events;

    public RequestService(ApprovalRequestRepository requests, AuditLogRepository audit,
                          UserRepository users, ApplicationEventPublisher events) {
        this.requests = requests;
        this.audit = audit;
        this.users = users;
        this.events = events;
    }

    public record NewRequest(RequestType type, String title, String description,
                             BigDecimal amount, LocalDate startDate, LocalDate endDate) {
    }

    @Transactional
    public ApprovalRequest submit(CurrentUser caller, NewRequest in) {
        validate(in);
        ApprovalRequest request = requests.save(new ApprovalRequest(caller.tenantId(), caller.userId(),
                in.type(), in.title(), in.description(), in.amount(), in.startDate(), in.endDate()));
        record(caller, request, null, RequestStatus.SUBMITTED, null);
        publish(caller, request, null);
        return request;
    }

    @Transactional
    public ApprovalRequest decide(CurrentUser caller, UUID requestId, RequestStatus target, String comment) {
        if (!caller.role().canReview()) {
            throw ApiException.forbidden("Only managers and admins can decide requests");
        }
        if (target == RequestStatus.REJECTED && (comment == null || comment.isBlank())) {
            throw ApiException.badRequest("A comment is required when rejecting a request");
        }
        ApprovalRequest request = requests.findByIdAndTenantId(requestId, caller.tenantId())
                .orElseThrow(() -> ApiException.notFound("Request"));
        if (request.getRequesterId().equals(caller.userId())) {
            throw ApiException.forbidden("You cannot decide your own request");
        }
        RequestStatus from = request.getStatus();
        if (!from.canTransitionTo(target)) {
            throw ApiException.conflict("Request is already " + from + " and can no longer be changed");
        }
        request.decide(target, caller.userId(), comment);
        requests.saveAndFlush(request); // flush so a concurrent decision fails here, before audit/notify
        record(caller, request, from, target, comment);
        publish(caller, request, comment);
        return request;
    }

    @Transactional(readOnly = true)
    public Page<ApprovalRequest> list(CurrentUser caller, RequestStatus status, Pageable pageable) {
        Specification<ApprovalRequest> spec = (root, q, cb) -> cb.equal(root.get("tenantId"), caller.tenantId());
        if (!caller.role().canReview()) { // employees only ever see their own requests
            spec = spec.and((root, q, cb) -> cb.equal(root.get("requesterId"), caller.userId()));
        }
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        return requests.findAll(spec, pageable);
    }

    @Transactional(readOnly = true)
    public ApprovalRequest get(CurrentUser caller, UUID requestId) {
        ApprovalRequest request = requests.findByIdAndTenantId(requestId, caller.tenantId())
                .orElseThrow(() -> ApiException.notFound("Request"));
        if (!caller.role().canReview() && !request.getRequesterId().equals(caller.userId())) {
            throw ApiException.notFound("Request"); // don't reveal that a colleague's request exists
        }
        return request;
    }

    @Transactional(readOnly = true)
    public List<AuditLog> auditTrail(CurrentUser caller, UUID requestId) {
        get(caller, requestId); // same visibility rules as the request itself
        return audit.findByTenantIdAndRequestIdOrderByCreatedAtAsc(caller.tenantId(), requestId);
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> auditLog(CurrentUser caller, Pageable pageable) {
        return audit.findByTenantId(caller.tenantId(), pageable);
    }

    private void record(CurrentUser caller, ApprovalRequest request, RequestStatus from,
                        RequestStatus to, String comment) {
        audit.save(new AuditLog(caller.tenantId(), request.getId(), caller.userId(), caller.email(),
                from, to, comment));
    }

    private void publish(CurrentUser caller, ApprovalRequest request, String comment) {
        String requesterEmail = users.findByIdAndTenantId(request.getRequesterId(), caller.tenantId())
                .orElseThrow().getEmail();
        events.publishEvent(new RequestStatusChanged(caller.tenantId(), request.getId(),
                requesterEmail, request.getTitle(), request.getStatus(), comment));
    }

    private static void validate(NewRequest in) {
        if (in.type() == RequestType.LEAVE) {
            if (in.startDate() == null || in.endDate() == null) {
                throw ApiException.badRequest("Leave requests need startDate and endDate");
            }
            if (in.endDate().isBefore(in.startDate())) {
                throw ApiException.badRequest("endDate must not be before startDate");
            }
        } else if (in.amount() == null || in.amount().signum() <= 0) {
            throw ApiException.badRequest("Expense requests need a positive amount");
        }
    }
}

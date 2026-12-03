package com.flowdesk.main.repo;

import com.flowdesk.main.domain.ApprovalRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ApprovalRequestRepository
        extends JpaRepository<ApprovalRequest, UUID>, JpaSpecificationExecutor<ApprovalRequest> {
    Optional<ApprovalRequest> findByIdAndTenantId(UUID id, UUID tenantId);
}

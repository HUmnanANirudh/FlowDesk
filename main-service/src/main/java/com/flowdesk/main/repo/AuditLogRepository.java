package com.flowdesk.main.repo;

import com.flowdesk.main.domain.AuditLog;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {
    List<AuditLog> findByTenantIdAndRequestIdOrderByCreatedAtAsc(UUID tenantId, UUID requestId);
    Page<AuditLog> findByTenantId(UUID tenantId, Pageable pageable);
}

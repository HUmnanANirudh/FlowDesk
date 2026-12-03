package com.flowdesk.main.repo;

import com.flowdesk.main.domain.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every query is scoped by tenantId; there is deliberately no tenant-less lookup. */
public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByTenantIdAndEmail(UUID tenantId, String email);
    Optional<User> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndEmail(UUID tenantId, String email);
    List<User> findAllByTenantIdOrderByFullName(UUID tenantId);
}

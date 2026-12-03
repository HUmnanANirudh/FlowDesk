package com.flowdesk.main.repo;

import com.flowdesk.main.domain.OutboxNotification;
import com.flowdesk.main.domain.OutboxStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface OutboxNotificationRepository extends JpaRepository<OutboxNotification, UUID> {

    /**
     * Claims due rows with {@code FOR UPDATE SKIP LOCKED} (lock timeout -2) so several service
     * instances can run the relay without delivering the same row twice.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select o from OutboxNotification o where o.status = :status and o.nextAttemptAt <= :now "
            + "order by o.nextAttemptAt")
    List<OutboxNotification> findDue(@Param("status") OutboxStatus status, @Param("now") Instant now,
                                     Pageable page);

    List<OutboxNotification> findByRequestIdOrderByCreatedAt(UUID requestId);
}

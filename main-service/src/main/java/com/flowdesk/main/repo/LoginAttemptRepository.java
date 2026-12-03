package com.flowdesk.main.repo;

import com.flowdesk.main.domain.LoginAttempt;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LoginAttemptRepository extends JpaRepository<LoginAttempt, String> {

    /** Row lock so concurrent failures for the same key are counted one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LoginAttempt a where a.keyHash = :key")
    Optional<LoginAttempt> findForUpdate(@Param("key") String key);
}

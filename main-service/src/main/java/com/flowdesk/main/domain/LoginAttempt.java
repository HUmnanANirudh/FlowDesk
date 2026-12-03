package com.flowdesk.main.domain;

import jakarta.persistence.*;
import java.time.Duration;
import java.time.Instant;

@Entity
@Table(name = "login_attempts")
public class LoginAttempt {

    @Id
    @Column(name = "key_hash")
    private String keyHash;

    @Column(name = "failed_count", nullable = false)
    private int failedCount;

    @Column(name = "last_failed_at", nullable = false)
    private Instant lastFailedAt;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    protected LoginAttempt() {
    }

    public LoginAttempt(String keyHash, Instant now) {
        this.keyHash = keyHash;
        this.lastFailedAt = now;
    }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    /**
     * Counts one more failure. Failures older than {@code window} are forgotten; reaching
     * {@code maxFailures} locks the key for {@code lockDuration} and starts a fresh count.
     */
    public void recordFailure(Instant now, int maxFailures, Duration window, Duration lockDuration) {
        if (lastFailedAt.plus(window).isBefore(now)) {
            failedCount = 0;
        }
        failedCount++;
        lastFailedAt = now;
        if (failedCount >= maxFailures) {
            lockedUntil = now.plus(lockDuration);
            failedCount = 0;
        }
    }

    public String getKeyHash() { return keyHash; }
    public int getFailedCount() { return failedCount; }
    public Instant getLastFailedAt() { return lastFailedAt; }
    public Instant getLockedUntil() { return lockedUntil; }
}

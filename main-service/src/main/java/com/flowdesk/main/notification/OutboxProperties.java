package com.flowdesk.main.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code notification.outbox.*} — retry policy of the outbox relay. */
@ConfigurationProperties("notification.outbox")
public record OutboxProperties(Duration pollInterval, Duration baseBackoff, Duration maxBackoff,
                               int maxAttempts, int batchSize) {
    public OutboxProperties {
        if (pollInterval == null) pollInterval = Duration.ofSeconds(1);
        if (baseBackoff == null) baseBackoff = Duration.ofSeconds(5);
        if (maxBackoff == null) maxBackoff = Duration.ofMinutes(5);
        if (maxAttempts <= 0) maxAttempts = 10;
        if (batchSize <= 0) batchSize = 20;
    }

    /** Exponential backoff: base * 2^(attemptsSoFar-1), capped at maxBackoff. */
    public Duration backoffAfter(int attemptsSoFar) {
        long factor = 1L << Math.min(Math.max(attemptsSoFar - 1, 0), 20);
        Duration d = baseBackoff.multipliedBy(factor);
        return d.compareTo(maxBackoff) > 0 ? maxBackoff : d;
    }
}

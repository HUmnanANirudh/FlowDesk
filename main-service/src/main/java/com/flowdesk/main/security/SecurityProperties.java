package com.flowdesk.main.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.security.*}: brute-force protection.
 * <ul>
 *   <li>{@code login}: after {@code maxFailures} failed logins for one (tenant, e-mail) within
 *       {@code failureWindow}, that login is locked for {@code lockDuration} (HTTP 429);</li>
 *   <li>{@code authRequestsPerMinute}: max POSTs to {@code /api/auth/**} per client IP per minute
 *       (HTTP 429); {@code <= 0} disables it.</li>
 * </ul>
 */
@ConfigurationProperties("app.security")
public record SecurityProperties(Login login, Integer authRequestsPerMinute) {

    public SecurityProperties {
        if (login == null) login = new Login(null, null, null);
        if (authRequestsPerMinute == null) authRequestsPerMinute = 30;
    }

    public record Login(Integer maxFailures, Duration failureWindow, Duration lockDuration) {
        public Login {
            if (maxFailures == null || maxFailures <= 0) maxFailures = 5;
            if (failureWindow == null) failureWindow = Duration.ofMinutes(15);
            if (lockDuration == null) lockDuration = Duration.ofMinutes(15);
        }
    }
}

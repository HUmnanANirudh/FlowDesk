package com.flowdesk.main.service;

import com.flowdesk.main.domain.LoginAttempt;
import com.flowdesk.main.repo.LoginAttemptRepository;
import com.flowdesk.main.security.SecurityProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Per-account lockout after repeated failed logins. Failures are persisted in their own transaction. */
@Service
public class LoginAttemptService {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);

    private final LoginAttemptRepository attempts;
    private final SecurityProperties.Login policy;

    public LoginAttemptService(LoginAttemptRepository attempts, SecurityProperties props) {
        this.attempts = attempts;
        this.policy = props.login();
    }

    public static String key(String tenantSlug, String email) {
        String raw = tenantSlug.trim().toLowerCase(Locale.ROOT) + "|" + email.trim().toLowerCase(Locale.ROOT);
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @throws ApiException 429 with Retry-After while the key is locked (even for a correct password). */
    @Transactional(readOnly = true)
    public void assertNotLocked(String key) {
        Instant now = Instant.now();
        attempts.findById(key).filter(a -> a.isLockedAt(now)).ifPresent(a -> {
            long seconds = Math.max(1, Duration.between(now, a.getLockedUntil()).toSeconds() + 1);
            throw ApiException.tooManyRequests(
                    "Too many failed login attempts. Try again in " + seconds + " seconds.", seconds);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String key) {
        try {
            Instant now = Instant.now();
            LoginAttempt attempt = attempts.findForUpdate(key).orElseGet(() -> new LoginAttempt(key, now));
            attempt.recordFailure(now, policy.maxFailures(), policy.failureWindow(), policy.lockDuration());
            attempts.saveAndFlush(attempt);
            if (attempt.isLockedAt(now)) {
                log.warn("Login locked until {} after repeated failures", attempt.getLockedUntil());
            }
        } catch (DataIntegrityViolationException e) {
            // Two first-ever failures raced on the insert; one failure goes uncounted — harmless.
            log.debug("Concurrent first failure for login key", e);
        }
    }

    @Transactional
    public void reset(String key) {
        if (attempts.existsById(key)) {
            attempts.deleteById(key);
        }
    }
}

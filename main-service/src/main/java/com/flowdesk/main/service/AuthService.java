package com.flowdesk.main.service;

import com.flowdesk.main.domain.RefreshToken;
import com.flowdesk.main.domain.Role;
import com.flowdesk.main.domain.Tenant;
import com.flowdesk.main.domain.User;
import com.flowdesk.main.repo.RefreshTokenRepository;
import com.flowdesk.main.repo.TenantRepository;
import com.flowdesk.main.repo.UserRepository;
import com.flowdesk.main.security.CurrentUser;
import com.flowdesk.main.security.JwtService;
import java.time.Instant;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final TenantRepository tenants;
    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final RefreshTokenService refreshService;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final LoginAttemptService loginAttempts;

    public AuthService(TenantRepository tenants, UserRepository users, RefreshTokenRepository refreshTokens,
                       RefreshTokenService refreshService, PasswordEncoder encoder, JwtService jwt,
                       LoginAttemptService loginAttempts) {
        this.tenants = tenants;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.refreshService = refreshService;
        this.encoder = encoder;
        this.jwt = jwt;
        this.loginAttempts = loginAttempts;
    }

    public record Session(String accessToken, long expiresInSeconds, String refreshToken, User user) {
    }

    /** Creates a tenant together with its first ADMIN and logs that admin in. */
    @Transactional
    public Session registerTenant(String tenantName, String slug, String adminEmail,
                                  String adminFullName, String password) {
        String normalizedSlug = slug.toLowerCase(Locale.ROOT);
        if (tenants.existsBySlug(normalizedSlug)) {
            throw ApiException.conflict("Tenant slug '" + normalizedSlug + "' is already taken");
        }
        Tenant tenant = tenants.save(new Tenant(tenantName, normalizedSlug));
        User admin = users.save(new User(tenant.getId(), normalize(adminEmail),
                encoder.encode(password), adminFullName, Role.ADMIN));
        return newSession(admin);
    }

    /**
     * Login with brute-force protection. Deliberately not one big transaction: a failed attempt
     * must be persisted even though we then throw. Locked keys answer 429 before any password
     * check, so the response never reveals whether the account exists.
     */
    public Session login(String tenantSlug, String email, String password) {
        String key = LoginAttemptService.key(tenantSlug, email);
        loginAttempts.assertNotLocked(key);
        User user;
        try {
            user = authenticate(tenantSlug, email, password);
        } catch (ApiException e) {
            loginAttempts.recordFailure(key);
            throw e;
        }
        loginAttempts.reset(key);
        return newSession(user);
    }

    User authenticate(String tenantSlug, String email, String password) {
        // Same error for unknown tenant / unknown user / wrong password / disabled user: don't leak which.
        var invalid = new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        Tenant tenant = tenants.findBySlug(tenantSlug.toLowerCase(Locale.ROOT)).orElseThrow(() -> invalid);
        User user = users.findByTenantIdAndEmail(tenant.getId(), normalize(email)).orElseThrow(() -> invalid);
        if (!encoder.matches(password, user.getPasswordHash()) || !user.isActive()) {
            throw invalid;
        }
        return user;
    }

    Session newSession(User user) {
        return new Session(jwt.issue(user), jwt.ttlSeconds(), refreshService.startFamily(user), user);
    }

    /**
     * Exchanges a refresh token for a new access + refresh token pair (rotation). Presenting a token
     * that was already rotated means it was probably stolen, so the whole family is revoked.
     * {@code noRollbackFor}: that revocation must be committed even though we then answer 401.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawRefreshToken) {
        var invalid = new ApiException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
        Instant now = Instant.now();
        RefreshToken stored = refreshTokens.findByTokenHash(RefreshTokenService.hash(rawRefreshToken))
                .orElseThrow(() -> invalid);

        if (stored.getRevokedAt() != null) {
            refreshTokens.revokeFamily(stored.getFamilyId(), now);
            throw invalid;
        }
        if (stored.getExpiresAt().isBefore(now)) {
            throw invalid;
        }
        User user = users.findByIdAndTenantId(stored.getUserId(), stored.getTenantId())
                .filter(User::isActive).orElseThrow(() -> invalid);

        if (refreshTokens.revoke(stored.getId(), now) == 0) { // lost a race with a concurrent refresh
            refreshTokens.revokeFamily(stored.getFamilyId(), now);
            throw invalid;
        }
        return new Session(jwt.issue(user), jwt.ttlSeconds(),
                refreshService.issue(user, stored.getFamilyId()), user);
    }

    /** Signs the caller out everywhere: all access tokens die immediately, all refresh tokens are revoked. */
    @Transactional
    public void logout(CurrentUser caller) {
        User user = users.findByIdAndTenantId(caller.userId(), caller.tenantId()).orElseThrow();
        user.invalidateTokens();
        users.save(user);
        refreshTokens.revokeAllForUser(user.getId(), Instant.now());
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}

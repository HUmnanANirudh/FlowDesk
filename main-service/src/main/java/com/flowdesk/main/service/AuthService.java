package com.flowdesk.main.service;

import com.flowdesk.main.domain.Role;
import com.flowdesk.main.domain.Tenant;
import com.flowdesk.main.domain.User;
import com.flowdesk.main.repo.TenantRepository;
import com.flowdesk.main.repo.UserRepository;
import com.flowdesk.main.security.JwtService;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final TenantRepository tenants;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthService(TenantRepository tenants, UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.tenants = tenants;
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    public record Session(String token, long expiresInSeconds, User user) {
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
        return new Session(jwt.issue(admin), jwt.ttlSeconds(), admin);
    }

    @Transactional(readOnly = true)
    public Session login(String tenantSlug, String email, String password) {
        // Same error for unknown tenant / unknown user / wrong password: don't leak which one.
        var invalid = new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        Tenant tenant = tenants.findBySlug(tenantSlug.toLowerCase(Locale.ROOT)).orElseThrow(() -> invalid);
        User user = users.findByTenantIdAndEmail(tenant.getId(), normalize(email)).orElseThrow(() -> invalid);
        if (!encoder.matches(password, user.getPasswordHash())) {
            throw invalid;
        }
        return new Session(jwt.issue(user), jwt.ttlSeconds(), user);
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}

package com.flowdesk.main.security;

import com.flowdesk.main.domain.Role;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The caller's identity, read from the verified JWT. The tenant id here is the
 * ONLY source of tenant scoping — it is never taken from request bodies or URLs.
 */
public record CurrentUser(UUID userId, UUID tenantId, Role role, String email) {

    public static CurrentUser from(Jwt jwt) {
        return new CurrentUser(
                UUID.fromString(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString("tenant_id")),
                Role.valueOf(jwt.getClaimAsString("role")),
                jwt.getClaimAsString("email"));
    }
}

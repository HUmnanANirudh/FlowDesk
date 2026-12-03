package com.flowdesk.main.security;

import com.flowdesk.main.domain.User;
import com.flowdesk.main.repo.UserRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Runs after the JWT signature/expiry are verified and ties the token to the live user row:
 * <ul>
 *   <li>unknown or deactivated user → 401;</li>
 *   <li>token version ({@code tv}) differs from the user's current one (logout / forced sign-out) → 401;</li>
 *   <li>the <b>role is taken from the database</b>, not the token, so promotions and demotions
 *       apply on the very next request instead of when the old token expires.</li>
 * </ul>
 * Cost: one primary-key lookup per authenticated request.
 */
@Component
public class UserBackedJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final UserRepository users;

    public UserBackedJwtConverter(UserRepository users) {
        this.users = users;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        User user;
        int tokenVersion;
        try {
            UUID userId = UUID.fromString(jwt.getSubject());
            UUID tenantId = UUID.fromString(jwt.getClaimAsString("tenant_id"));
            Long tv = jwt.getClaim("tv");
            if (tv == null) {
                throw new InvalidBearerTokenException("Token has no version");
            }
            tokenVersion = tv.intValue();
            user = users.findByIdAndTenantId(userId, tenantId)
                    .orElseThrow(() -> new InvalidBearerTokenException("Unknown user"));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidBearerTokenException("Malformed token claims");
        }
        if (!user.isActive() || user.getTokenVersion() != tokenVersion) {
            throw new InvalidBearerTokenException("Token is no longer valid");
        }

        // Rebuild the Jwt with the authoritative role/e-mail so CurrentUser.from(jwt) sees fresh data.
        Jwt fresh = Jwt.withTokenValue(jwt.getTokenValue())
                .headers(h -> h.putAll(jwt.getHeaders()))
                .claims(c -> {
                    c.putAll(jwt.getClaims());
                    c.put("role", user.getRole().name());
                    c.put("email", user.getEmail());
                })
                .build();
        return new JwtAuthenticationToken(fresh,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())), user.getId().toString());
    }
}

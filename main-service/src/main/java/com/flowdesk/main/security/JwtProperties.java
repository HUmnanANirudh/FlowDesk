package com.flowdesk.main.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code app.jwt.*}. The secret must be at least 32 bytes (HS256). */
@ConfigurationProperties("app.jwt")
public record JwtProperties(String secret, Duration ttl) {
    public JwtProperties {
        if (secret == null || secret.getBytes().length < 32) {
            throw new IllegalArgumentException("app.jwt.secret must be at least 32 bytes");
        }
        if (ttl == null) {
            ttl = Duration.ofHours(1);
        }
    }
}

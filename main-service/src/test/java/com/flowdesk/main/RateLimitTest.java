package com.flowdesk.main;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Per-IP rate limit on /api/auth/** (limit lowered to 5/min for this test class only). */
@TestPropertySource(properties = "app.security.auth-requests-per-minute=5")
class RateLimitTest extends ApiTestSupport {

    @Test
    void authEndpointsAreLimitedPerClientIpButOtherEndpointsAreNot() throws Exception {
        var login = Map.of("tenantSlug", "some-tenant", "email", "a@b.com", "password", "password123");

        for (int i = 0; i < 5; i++) {
            post("/api/auth/login", null, login).andExpect(status().isUnauthorized());
        }
        post("/api/auth/login", null, login)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        // The limit is shared by all /api/auth POSTs (registration spam, refresh spraying)...
        post("/api/auth/register-tenant", null, Map.of("tenantName", "X", "slug", "rate-limited",
                "adminEmail", "x@x.com", "adminFullName", "X", "password", "password123"))
                .andExpect(status().isTooManyRequests());
        post("/api/auth/refresh", null, Map.of("refreshToken", "abc")).andExpect(status().isTooManyRequests());
        // ...but ordinary API traffic and health checks are untouched.
        get("/api/requests", null).andExpect(status().isUnauthorized());
        get("/actuator/health", null).andExpect(status().isOk());
    }
}

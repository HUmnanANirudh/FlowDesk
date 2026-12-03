package com.flowdesk.main;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Per-account lockout after repeated failed logins (max-failures = 5 by default). */
class LoginProtectionTest extends ApiTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    private void badLogin(String slug, String email, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            post("/api/auth/login", null, Map.of("tenantSlug", slug, "email", email, "password", "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }
    }

    private org.springframework.test.web.servlet.ResultActions goodLogin(String slug, String email) throws Exception {
        return post("/api/auth/login", null, Map.of("tenantSlug", slug, "email", email, "password", "password123"));
    }

    @Test
    void fiveFailuresLockTheLoginEvenForTheCorrectPassword() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 5);

        goodLogin(t.slug(), t.employeeEmail())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void fewerFailuresDoNotLock() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 4);

        goodLogin(t.slug(), t.employeeEmail()).andExpect(status().isOk());
    }

    @Test
    void successfulLoginResetsTheFailureCount() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 4);
        goodLogin(t.slug(), t.employeeEmail()).andExpect(status().isOk());
        badLogin(t.slug(), t.employeeEmail(), 4); // would be 8 total without the reset

        goodLogin(t.slug(), t.employeeEmail()).andExpect(status().isOk());
    }

    @Test
    void lockoutIsPerAccountNotPerTenantOrGlobal() throws Exception {
        var a = newTenant();
        var b = newTenant();
        badLogin(a.slug(), a.employeeEmail(), 5);

        goodLogin(a.slug(), a.employeeEmail()).andExpect(status().isTooManyRequests());
        goodLogin(a.slug(), "manager@" + a.slug() + ".com").andExpect(status().isOk()); // colleague unaffected
        goodLogin(b.slug(), b.employeeEmail()).andExpect(status().isOk());              // other tenant unaffected
    }

    @Test
    void unknownAccountsAreThrottledIdenticallySoLockoutDoesNotRevealWhichAccountsExist() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), "ghost@nowhere.com", 5);
        badLogin("no-such-tenant", "ghost@nowhere.com", 5);

        post("/api/auth/login", null, Map.of("tenantSlug", t.slug(), "email", "ghost@nowhere.com",
                "password", "password123")).andExpect(status().isTooManyRequests());
        post("/api/auth/login", null, Map.of("tenantSlug", "no-such-tenant", "email", "ghost@nowhere.com",
                "password", "password123")).andExpect(status().isTooManyRequests());
    }

    @Test
    void lockoutIsCaseInsensitiveOnTheEmail() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 3);
        badLogin(t.slug(), t.employeeEmail().toUpperCase(), 2);

        goodLogin(t.slug(), t.employeeEmail()).andExpect(status().isTooManyRequests());
    }

    @Test
    void lockExpires() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 5);
        goodLogin(t.slug(), t.employeeEmail()).andExpect(status().isTooManyRequests());

        jdbc.update("update login_attempts set locked_until = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)));

        goodLogin(t.slug(), t.employeeEmail()).andExpect(status().isOk());
    }

    @Test
    void lockedLoginAlsoDoesNotDisturbExistingSessions() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 5);

        get("/api/requests", t.employeeToken()).andExpect(status().isOk());
    }

    @Test
    void failuresStorePrivacyPreservingKeysOnly() throws Exception {
        var t = newTenant();
        badLogin(t.slug(), t.employeeEmail(), 1);

        var keys = jdbc.queryForList("select key_hash from login_attempts", String.class);
        assertThat(keys).isNotEmpty().allMatch(k -> k.matches("[0-9a-f]{64}"));
        assertThat(String.join(",", keys)).doesNotContain(t.employeeEmail());
    }
}

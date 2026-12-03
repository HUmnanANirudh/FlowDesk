package com.flowdesk.main;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Refresh-token rotation, immediate role changes, deactivation and logout. */
class TokenLifecycleTest extends ApiTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    private JsonNode loginFull(String slug, String email) throws Exception {
        return body(post("/api/auth/login", null, Map.of("tenantSlug", slug, "email", email,
                "password", "password123")).andExpect(status().isOk()));
    }

    private ResultActionsHolder refresh(String refreshToken) throws Exception {
        return new ResultActionsHolder(post("/api/auth/refresh", null, Map.of("refreshToken", refreshToken)));
    }

    private record ResultActionsHolder(org.springframework.test.web.servlet.ResultActions r) {
    }

    // ---- refresh tokens -------------------------------------------------------------------------

    @Test
    void loginReturnsAShortLivedAccessTokenAndARefreshToken() throws Exception {
        var t = newTenant();
        var session = loginFull(t.slug(), t.employeeEmail());

        assertThat(session.get("refreshToken").asText()).hasSizeGreaterThan(30);
        assertThat(session.get("expiresInSeconds").asLong()).isEqualTo(15 * 60);
    }

    @Test
    void refreshIssuesAWorkingNewPairAndRotatesTheRefreshToken() throws Exception {
        var t = newTenant();
        var first = loginFull(t.slug(), t.employeeEmail());

        var second = body(refresh(first.get("refreshToken").asText()).r().andExpect(status().isOk()));

        assertThat(second.get("refreshToken").asText()).isNotEqualTo(first.get("refreshToken").asText());
        get("/api/requests", second.get("accessToken").asText()).andExpect(status().isOk());
    }

    @Test
    void reusingARotatedRefreshTokenIsRejectedAndRevokesTheWholeFamily() throws Exception {
        var t = newTenant();
        var first = loginFull(t.slug(), t.employeeEmail());
        var second = body(refresh(first.get("refreshToken").asText()).r().andExpect(status().isOk()));

        // An attacker (or a buggy client) replays the old token: rejected...
        refresh(first.get("refreshToken").asText()).r().andExpect(status().isUnauthorized());
        // ...and the legitimate newest token of that family is burned too.
        refresh(second.get("refreshToken").asText()).r().andExpect(status().isUnauthorized());
    }

    @Test
    void separateLoginsHaveIndependentFamilies() throws Exception {
        var t = newTenant();
        var phone = loginFull(t.slug(), t.employeeEmail());
        var laptop = loginFull(t.slug(), t.employeeEmail());

        refresh(phone.get("refreshToken").asText()).r().andExpect(status().isOk());
        refresh(laptop.get("refreshToken").asText()).r().andExpect(status().isOk());
    }

    @Test
    void garbageAndExpiredRefreshTokensAreRejected() throws Exception {
        var t = newTenant();
        refresh("not-a-real-token").r().andExpect(status().isUnauthorized());
        post("/api/auth/refresh", null, Map.of()).andExpect(status().isBadRequest());

        var session = loginFull(t.slug(), t.employeeEmail());
        jdbc.update("update refresh_tokens set expires_at = ? where user_id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)),
                UUID.fromString(session.get("userId").asText()));
        refresh(session.get("refreshToken").asText()).r().andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokensAreStoredOnlyAsHashes() throws Exception {
        var t = newTenant();
        var session = loginFull(t.slug(), t.employeeEmail());

        Integer plaintextRows = jdbc.queryForObject("select count(*) from refresh_tokens where token_hash = ?",
                Integer.class, session.get("refreshToken").asText());
        assertThat(plaintextRows).isZero();
    }

    // ---- role changes ---------------------------------------------------------------------------

    @Test
    void promotionAppliesToTheUsersExistingTokenImmediately() throws Exception {
        var t = newTenant();
        String request = submitLeave(t.managerToken());
        post("/api/requests/" + request + "/approve", t.employeeToken(), Map.of()).andExpect(status().isForbidden());

        patch("/api/users/" + t.employeeId(), t.adminToken(), Map.of("role", "MANAGER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("MANAGER"));

        // Same token as before the promotion — no re-login needed.
        post("/api/requests/" + request + "/approve", t.employeeToken(), Map.of()).andExpect(status().isOk());
    }

    @Test
    void demotionAppliesToTheUsersExistingTokenImmediately() throws Exception {
        var t = newTenant();
        String request = submitLeave(t.employeeToken());

        patch("/api/users/" + t.managerId(), t.adminToken(), Map.of("role", "EMPLOYEE")).andExpect(status().isOk());

        post("/api/requests/" + request + "/approve", t.managerToken(), Map.of()).andExpect(status().isForbidden());
        get("/api/requests", t.managerToken()).andExpect(jsonPath("$.totalItems").value(0)); // sees only own now
    }

    @Test
    void adminRulesForUpdatingUsers() throws Exception {
        var t = newTenant();
        var other = newTenant();

        patch("/api/users/" + t.employeeId(), t.employeeToken(), Map.of("role", "ADMIN")).andExpect(status().isForbidden());
        patch("/api/users/" + t.employeeId(), t.managerToken(), Map.of("role", "ADMIN")).andExpect(status().isForbidden());
        patch("/api/users/" + t.adminId(), t.adminToken(), Map.of("role", "EMPLOYEE")).andExpect(status().isBadRequest());
        patch("/api/users/" + t.adminId(), t.adminToken(), Map.of("active", false)).andExpect(status().isBadRequest());
        patch("/api/users/" + t.employeeId(), t.adminToken(), Map.of()).andExpect(status().isBadRequest());
        patch("/api/users/" + UUID.randomUUID(), t.adminToken(), Map.of("role", "ADMIN")).andExpect(status().isNotFound());
        patch("/api/users/" + t.employeeId(), other.adminToken(), Map.of("role", "ADMIN")).andExpect(status().isNotFound());
    }

    // ---- deactivation ---------------------------------------------------------------------------

    @Test
    void deactivatedUserLosesAccessImmediatelyEverywhere() throws Exception {
        var t = newTenant();
        var session = loginFull(t.slug(), t.employeeEmail());
        String access = session.get("accessToken").asText();
        get("/api/requests", access).andExpect(status().isOk());

        patch("/api/users/" + t.employeeId(), t.adminToken(), Map.of("active", false))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));

        get("/api/requests", access).andExpect(status().isUnauthorized());                       // access token
        refresh(session.get("refreshToken").asText()).r().andExpect(status().isUnauthorized());  // refresh token
        post("/api/auth/login", null, Map.of("tenantSlug", t.slug(), "email", t.employeeEmail(),
                "password", "password123")).andExpect(status().isUnauthorized());               // new login
    }

    @Test
    void reactivatedUserCanLogInAgainButOldTokensStayDead() throws Exception {
        var t = newTenant();
        patch("/api/users/" + t.employeeId(), t.adminToken(), Map.of("active", false)).andExpect(status().isOk());
        patch("/api/users/" + t.employeeId(), t.adminToken(), Map.of("active", true)).andExpect(status().isOk());

        get("/api/requests", t.employeeToken()).andExpect(status().isUnauthorized()); // pre-deactivation token
        get("/api/requests", login(t.slug(), t.employeeEmail())).andExpect(status().isOk());
    }

    // ---- logout ---------------------------------------------------------------------------------

    @Test
    void logoutInvalidatesAllOfTheUsersTokensButNotOtherUsers() throws Exception {
        var t = newTenant();
        var session = loginFull(t.slug(), t.employeeEmail());
        String access = session.get("accessToken").asText();

        post("/api/auth/logout", access, Map.of()).andExpect(status().isNoContent());

        get("/api/requests", access).andExpect(status().isUnauthorized());
        get("/api/requests", t.employeeToken()).andExpect(status().isUnauthorized()); // other session, same user
        refresh(session.get("refreshToken").asText()).r().andExpect(status().isUnauthorized());
        get("/api/requests", t.managerToken()).andExpect(status().isOk());             // someone else: unaffected
        get("/api/requests", login(t.slug(), t.employeeEmail())).andExpect(status().isOk()); // can log in again
    }

    @Test
    void logoutRequiresAuthentication() throws Exception {
        post("/api/auth/logout", null, Map.of()).andExpect(status().isUnauthorized());
    }
}

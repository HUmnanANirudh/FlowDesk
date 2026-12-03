package com.flowdesk.main;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tenant A's data must be invisible and untouchable to tenant B, even for B's admin. */
class TenantIsolationTest extends ApiTestSupport {

    @Test
    void otherTenantsRequestsAreInvisibleAndUntouchable() throws Exception {
        var a = newTenant();
        var b = newTenant();
        String aRequest = submitLeave(a.employeeToken());

        for (String token : new String[]{b.adminToken(), b.managerToken(), b.employeeToken()}) {
            get("/api/requests/" + aRequest, token).andExpect(status().isNotFound());
            get("/api/requests/" + aRequest + "/audit", token).andExpect(status().isNotFound());
        }
        post("/api/requests/" + aRequest + "/approve", b.adminToken(), Map.of()).andExpect(status().isNotFound());
        post("/api/requests/" + aRequest + "/reject", b.adminToken(), Map.of("comment", "x"))
                .andExpect(status().isNotFound());

        // ...and A's request is still untouched.
        get("/api/requests/" + aRequest, a.managerToken()).andExpect(jsonPath("$.status").value("SUBMITTED"));
    }

    @Test
    void listsAreScopedToTheCallersTenant() throws Exception {
        var a = newTenant();
        var b = newTenant();
        submitLeave(a.employeeToken());
        submitLeave(a.employeeToken());
        submitLeave(b.employeeToken());

        get("/api/requests", a.adminToken()).andExpect(jsonPath("$.totalItems").value(2));
        get("/api/requests", b.adminToken()).andExpect(jsonPath("$.totalItems").value(1));
        get("/api/audit-logs", b.adminToken()).andExpect(jsonPath("$.totalItems").value(1));
        get("/api/users", b.adminToken()).andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void loginIsScopedToTheTenantSlug() throws Exception {
        var a = newTenant();
        var b = newTenant();
        // a's employee exists in tenant a only.
        post("/api/auth/login", null, Map.of("tenantSlug", b.slug(), "email", a.employeeEmail(),
                "password", "password123")).andExpect(status().isUnauthorized());
    }
}

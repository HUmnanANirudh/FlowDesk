package com.flowdesk.main;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;

class RoleAccessTest extends ApiTestSupport {

    @Test
    void onlyAdminsManageUsers() throws Exception {
        var t = newTenant();
        var newUser = Map.of("email", "n@x.com", "fullName", "N", "password", "password123", "role", "EMPLOYEE");

        post("/api/users", t.employeeToken(), newUser).andExpect(status().isForbidden());
        post("/api/users", t.managerToken(), newUser).andExpect(status().isForbidden());
        get("/api/users", t.employeeToken()).andExpect(status().isForbidden());
        get("/api/users", t.adminToken()).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void duplicateEmailInSameTenantIsConflict() throws Exception {
        var t = newTenant();
        post("/api/users", t.adminToken(), Map.of("email", t.employeeEmail().toUpperCase(), "fullName", "N",
                "password", "password123", "role", "EMPLOYEE")).andExpect(status().isConflict());
    }

    @Test
    void employeesCannotDecide() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());

        post("/api/requests/" + id + "/approve", t.employeeToken(), Map.of()).andExpect(status().isForbidden());
        post("/api/requests/" + id + "/reject", t.employeeToken(), Map.of("comment", "no"))
                .andExpect(status().isForbidden());
    }

    @Test
    void auditLogEndpointIsAdminOnly() throws Exception {
        var t = newTenant();
        get("/api/audit-logs", t.employeeToken()).andExpect(status().isForbidden());
        get("/api/audit-logs", t.managerToken()).andExpect(status().isForbidden());
        get("/api/audit-logs", t.adminToken()).andExpect(status().isOk());
    }
}

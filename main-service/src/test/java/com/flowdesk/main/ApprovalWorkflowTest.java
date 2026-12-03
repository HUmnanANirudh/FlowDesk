package com.flowdesk.main;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

class ApprovalWorkflowTest extends ApiTestSupport {

    @Test
    void fullHappyPathWithAuditTrail() throws Exception {
        var t = newTenant();

        var created = body(post("/api/requests", t.employeeToken(), Map.of("type", "EXPENSE", "title", "Laptop",
                "amount", 1200.50)).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("SUBMITTED")));
        String id = created.get("id").asText();
        assertThat(created.get("requesterId").asText()).isEqualTo(t.employeeId().toString());

        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of("comment", "Go ahead"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value(t.managerId().toString()))
                .andExpect(jsonPath("$.decisionComment").value("Go ahead"));

        // The requester can read the full trail: creation, then the decision.
        get("/api/requests/" + id + "/audit", t.employeeToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$[0].toStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$[0].actorId").value(t.employeeId().toString()))
                .andExpect(jsonPath("$[0].actorEmail").value(t.employeeEmail()))
                .andExpect(jsonPath("$[1].fromStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$[1].toStatus").value("APPROVED"))
                .andExpect(jsonPath("$[1].actorId").value(t.managerId().toString()))
                .andExpect(jsonPath("$[1].comment").value("Go ahead"))
                .andExpect(jsonPath("$[1].createdAt").exists());
    }

    @Test
    void rejectRequiresCommentAndIsRecorded() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());

        post("/api/requests/" + id + "/reject", t.managerToken(), Map.of()).andExpect(status().isBadRequest());
        post("/api/requests/" + id + "/reject", t.managerToken(), Map.of("comment", "Team is short"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));

        get("/api/requests/" + id + "/audit", t.managerToken())
                .andExpect(jsonPath("$[1].toStatus").value("REJECTED"));
    }

    @Test
    void decidedRequestCannotBeDecidedAgain() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of()).andExpect(status().isOk());

        post("/api/requests/" + id + "/approve", t.adminToken(), Map.of()).andExpect(status().isConflict());
        post("/api/requests/" + id + "/reject", t.adminToken(), Map.of("comment", "late")).andExpect(status().isConflict());

        // The rejected second attempts must not have written audit rows.
        get("/api/requests/" + id + "/audit", t.adminToken()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void cannotDecideYourOwnRequest() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.managerToken());

        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of()).andExpect(status().isForbidden());
        post("/api/requests/" + id + "/approve", t.adminToken(), Map.of()).andExpect(status().isOk());
    }

    @Test
    void employeesOnlySeeTheirOwnRequestsManagersSeeAll() throws Exception {
        var t = newTenant();
        String mine = submitLeave(t.employeeToken());
        String managers = submitLeave(t.managerToken());

        get("/api/requests", t.employeeToken())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(mine));
        get("/api/requests/" + managers, t.employeeToken()).andExpect(status().isNotFound());
        get("/api/requests/" + managers + "/audit", t.employeeToken()).andExpect(status().isNotFound());

        get("/api/requests", t.managerToken()).andExpect(jsonPath("$.totalItems").value(2));
        get("/api/requests/" + mine, t.managerToken()).andExpect(status().isOk());
    }

    @Test
    void statusFilterAndPaging() throws Exception {
        var t = newTenant();
        String a = submitLeave(t.employeeToken());
        submitLeave(t.employeeToken());
        post("/api/requests/" + a + "/approve", t.managerToken(), Map.of()).andExpect(status().isOk());

        get("/api/requests?status=APPROVED", t.managerToken()).andExpect(jsonPath("$.totalItems").value(1));
        get("/api/requests?status=SUBMITTED", t.managerToken()).andExpect(jsonPath("$.totalItems").value(1));
        get("/api/requests?size=1", t.managerToken())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalPages").value(2));
        get("/api/requests?status=BOGUS", t.managerToken()).andExpect(status().isBadRequest());
    }

    @Test
    void inputValidation() throws Exception {
        var t = newTenant();
        post("/api/requests", t.employeeToken(), Map.of("type", "LEAVE", "title", "x"))
                .andExpect(status().isBadRequest());
        post("/api/requests", t.employeeToken(), Map.of("type", "LEAVE", "title", "x",
                "startDate", "2030-02-10", "endDate", "2030-02-01")).andExpect(status().isBadRequest());
        post("/api/requests", t.employeeToken(), Map.of("type", "EXPENSE", "title", "x"))
                .andExpect(status().isBadRequest());
        post("/api/requests", t.employeeToken(), Map.of("type", "EXPENSE", "title", "x", "amount", -5))
                .andExpect(status().isBadRequest());
        post("/api/requests", t.employeeToken(), Map.of("type", "NOPE", "title", "x"))
                .andExpect(status().isBadRequest());
        post("/api/requests", t.employeeToken(), Map.of("type", "LEAVE", "title", " "))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownRequestIdIsNotFound() throws Exception {
        var t = newTenant();
        get("/api/requests/" + UUID.randomUUID(), t.managerToken()).andExpect(status().isNotFound());
        post("/api/requests/" + UUID.randomUUID() + "/approve", t.managerToken(), Map.of())
                .andExpect(status().isNotFound());
    }

    @Test
    void adminSeesTenantWideAuditLog() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of()).andExpect(status().isOk());

        get("/api/audit-logs", t.adminToken())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].toStatus").value("APPROVED")); // newest first
    }

    @Test
    void requesterIsNotifiedOnSubmitAndDecision() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of("comment", "Enjoy")).andExpect(status().isOk());

        verify(notifications, timeout(3000)).send(any(), eq(t.employeeEmail()),
                ArgumentMatchers.startsWith("Request submitted"), any(), eq(UUID.fromString(id)));
        verify(notifications, timeout(3000)).send(any(), eq(t.employeeEmail()),
                ArgumentMatchers.startsWith("Request approved"), ArgumentMatchers.contains("Enjoy"),
                eq(UUID.fromString(id)));
    }

    @Test
    void notificationFailureNeverBreaksTheApproval() throws Exception {
        var t = newTenant();
        doThrow(new RuntimeException("notification service down")).when(notifications)
                .send(any(), any(), any(), any(), any());

        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of()).andExpect(status().isOk());
        get("/api/requests/" + id, t.employeeToken()).andExpect(jsonPath("$.status").value("APPROVED"));
    }
}

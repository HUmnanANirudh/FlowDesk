package com.flowdesk.main;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowdesk.main.domain.OutboxNotification;
import com.flowdesk.main.domain.OutboxStatus;
import com.flowdesk.main.repo.OutboxNotificationRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The notification outbox: durability, retries with the same idempotency key, dead-lettering, atomicity. */
class OutboxNotificationTest extends ApiTestSupport {

    @Autowired
    OutboxNotificationRepository outbox;

    private List<OutboxNotification> rowsFor(String requestId) {
        return outbox.findByRequestIdOrderByCreatedAt(UUID.fromString(requestId));
    }

    private void awaitAllSent(String requestId, int expectedRows) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var rows = rowsFor(requestId);
            assertThat(rows).hasSize(expectedRows);
            assertThat(rows).allMatch(r -> r.getStatus() == OutboxStatus.SENT);
        });
    }

    @Test
    void requesterIsNotifiedOnSubmitAndDecisionWithTheOutboxRowIdAsKey() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of("comment", "Enjoy"))
                .andExpect(status().isOk());

        awaitAllSent(id, 2);
        var calls = notifications.callsWhere(c -> c.requestId().toString().equals(id));
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).subject()).startsWith("Request submitted");
        assertThat(calls.get(1).subject()).startsWith("Request approved");
        assertThat(calls.get(1).body()).contains("Enjoy");
        assertThat(calls).allMatch(c -> c.recipient().equals(t.employeeEmail()));
        assertThat(calls.stream().map(c -> c.key()).distinct()).hasSize(2);
        assertThat(rowsFor(id).stream().map(OutboxNotification::getId).toList())
                .containsExactlyInAnyOrderElementsOf(calls.stream().map(c -> c.key()).toList());
    }

    @Test
    void notificationIsPersistedEvenWhileTheNotificationServiceIsDown() throws Exception {
        var t = newTenant();
        notifications.alwaysThrow();

        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of()).andExpect(status().isOk());
        get("/api/requests/" + id, t.employeeToken()).andExpect(status().isOk());

        // The rows exist right away (they were written in the business transaction)...
        assertThat(rowsFor(id)).hasSize(2);
        // ...and a "crash" here would lose nothing: they are still in the database, not in memory.
        assertThat(rowsFor(id)).allMatch(r -> r.getStatus() != OutboxStatus.SENT);
    }

    @Test
    void failedDeliveriesAreRetriedWithTheSameKeyUntilTheyEventuallySucceed() throws Exception {
        var t = newTenant();
        notifications.acceptWhen(n -> n > 3); // first three calls (any row) fail

        String id = submitLeave(t.employeeToken());

        awaitAllSent(id, 1);
        var calls = notifications.callsWhere(c -> c.requestId().toString().equals(id));
        assertThat(calls).hasSize(4);
        assertThat(calls.stream().map(c -> c.key()).distinct()).hasSize(1); // same idempotency key every retry
        assertThat(rowsFor(id).get(0).getAttempts()).isEqualTo(4);
    }

    @Test
    void givesUpAfterMaxAttemptsAndParksTheRowAsFailed() throws Exception {
        var t = newTenant();
        notifications.alwaysRefuse();

        String id = submitLeave(t.employeeToken());

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var row = rowsFor(id).get(0);
            assertThat(row.getStatus()).isEqualTo(OutboxStatus.FAILED);
            assertThat(row.getAttempts()).isEqualTo(5); // notification.outbox.max-attempts in application-test.yml
            assertThat(row.getLastError()).isNotBlank();
        });
        int callsAtGiveUp = notifications.calls().size();
        Thread.sleep(300);
        assertThat(notifications.calls()).hasSize(callsAtGiveUp); // no more retries once FAILED
    }

    @Test
    void rolledBackBusinessChangesLeaveNoOutboxRows() throws Exception {
        var t = newTenant();
        String id = submitLeave(t.employeeToken());
        post("/api/requests/" + id + "/approve", t.managerToken(), Map.of()).andExpect(status().isOk());
        awaitAllSent(id, 2);

        // Rejected attempts (409 / 403 / 400) must not enqueue anything.
        post("/api/requests/" + id + "/reject", t.adminToken(), Map.of("comment", "late")).andExpect(status().isConflict());
        post("/api/requests/" + id + "/approve", t.employeeToken(), Map.of()).andExpect(status().isForbidden());
        post("/api/requests", t.employeeToken(), Map.of("type", "LEAVE", "title", "bad")).andExpect(status().isBadRequest());

        assertThat(rowsFor(id)).hasSize(2);
    }
}

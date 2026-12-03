package com.flowdesk.main.domain;

import static com.flowdesk.main.domain.RequestStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestStatusTest {

    @Test
    void submittedCanBeApprovedOrRejected() {
        assertThat(SUBMITTED.canTransitionTo(APPROVED)).isTrue();
        assertThat(SUBMITTED.canTransitionTo(REJECTED)).isTrue();
    }

    @Test
    void terminalStatesCannotMove() {
        for (RequestStatus from : new RequestStatus[]{APPROVED, REJECTED}) {
            for (RequestStatus to : RequestStatus.values()) {
                assertThat(from.canTransitionTo(to)).as(from + " -> " + to).isFalse();
            }
        }
    }

    @Test
    void submittedCannotStaySubmitted() {
        assertThat(SUBMITTED.canTransitionTo(SUBMITTED)).isFalse();
    }

    @Test
    void entityRefusesIllegalTransition() {
        var r = new ApprovalRequest(UUID.randomUUID(), UUID.randomUUID(), RequestType.EXPENSE, "t", null,
                java.math.BigDecimal.TEN, null, null);
        r.decide(APPROVED, UUID.randomUUID(), "ok");

        assertThat(r.getStatus()).isEqualTo(APPROVED);
        assertThat(r.getDecidedAt()).isNotNull();
        assertThatThrownBy(() -> r.decide(REJECTED, UUID.randomUUID(), "no"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void onlyManagersAndAdminsCanReview() {
        assertThat(Role.EMPLOYEE.canReview()).isFalse();
        assertThat(Role.MANAGER.canReview()).isTrue();
        assertThat(Role.ADMIN.canReview()).isTrue();
    }
}

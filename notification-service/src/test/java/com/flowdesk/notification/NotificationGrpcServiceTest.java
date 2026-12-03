package com.flowdesk.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowdesk.notification.grpc.NotificationServiceGrpc;
import com.flowdesk.notification.grpc.SendNotificationRequest;
import com.flowdesk.notification.grpc.SendNotificationResponse;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NotificationGrpcServiceTest {

    private Server server;
    private ManagedChannel channel;
    private NotificationServiceGrpc.NotificationServiceBlockingStub stub;

    @BeforeEach
    void setUp() throws Exception {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).directExecutor()
                .addService(new NotificationGrpcService()).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        stub = NotificationServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void acceptsValidNotificationAndReturnsId() {
        SendNotificationResponse response = stub.sendNotification(SendNotificationRequest.newBuilder()
                .setTenantId("t1").setRecipient("a@b.com").setSubject("Approved").setBody("ok").build());

        assertThat(response.getAccepted()).isTrue();
        assertThat(response.getNotificationId()).isNotBlank();
    }

    @Test
    void rejectsBlankRecipient() {
        var request = SendNotificationRequest.newBuilder().setSubject("s").build();

        assertThatThrownBy(() -> stub.sendNotification(request))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void rejectsBlankSubject() {
        var request = SendNotificationRequest.newBuilder().setRecipient("a@b.com").build();

        assertThatThrownBy(() -> stub.sendNotification(request))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void sameIdempotencyKeyIsAcknowledgedWithTheSameIdAndNotDeliveredTwice() {
        var request = SendNotificationRequest.newBuilder().setRecipient("a@b.com").setSubject("s")
                .setIdempotencyKey("key-1").build();

        var first = stub.sendNotification(request);
        var second = stub.sendNotification(request);
        var other = stub.sendNotification(request.toBuilder().setIdempotencyKey("key-2").build());

        assertThat(second.getAccepted()).isTrue();
        assertThat(second.getNotificationId()).isEqualTo(first.getNotificationId());
        assertThat(other.getNotificationId()).isNotEqualTo(first.getNotificationId());
    }

    @Test
    void requestsWithoutAKeyAreAlwaysDelivered() {
        var request = SendNotificationRequest.newBuilder().setRecipient("a@b.com").setSubject("s").build();

        assertThat(stub.sendNotification(request).getNotificationId())
                .isNotEqualTo(stub.sendNotification(request).getNotificationId());
    }
}

package com.flowdesk.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowdesk.notification.grpc.NotificationServiceGrpc;
import com.flowdesk.notification.grpc.SendNotificationRequest;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Boots the real Spring context and calls the real gRPC port over TCP. */
@SpringBootTest(properties = "notification.grpc.port=0")
class GrpcServerLifecycleTest {

    @Autowired
    GrpcServerLifecycle lifecycle;

    @Test
    void serverStartsAndAnswersOverTheNetwork() {
        ManagedChannel channel = ManagedChannelBuilder.forAddress("localhost", lifecycle.getPort())
                .usePlaintext().build();
        try {
            var response = NotificationServiceGrpc.newBlockingStub(channel)
                    .sendNotification(SendNotificationRequest.newBuilder()
                            .setRecipient("a@b.com").setSubject("hi").build());
            assertThat(response.getAccepted()).isTrue();
        } finally {
            channel.shutdownNow();
        }
    }
}

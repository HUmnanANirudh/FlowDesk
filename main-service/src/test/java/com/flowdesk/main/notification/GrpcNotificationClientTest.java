package com.flowdesk.main.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowdesk.notification.grpc.NotificationServiceGrpc;
import com.flowdesk.notification.grpc.SendNotificationRequest;
import com.flowdesk.notification.grpc.SendNotificationResponse;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Exercises the client against a real gRPC server over a TCP socket (fake server implementation). */
class GrpcNotificationClientTest {

    private Server server;
    private GrpcNotificationClient client;

    @AfterEach
    void tearDown() throws Exception {
        if (client != null) client.shutdown();
        if (server != null) server.shutdownNow();
    }

    private GrpcNotificationClient clientFor(int port, Duration timeout) {
        client = new GrpcNotificationClient(
                ManagedChannelBuilder.forAddress("localhost", port).usePlaintext().build(), timeout);
        return client;
    }

    @Test
    void sendsAllFieldsAndReportsAcceptance() throws Exception {
        List<SendNotificationRequest> received = new CopyOnWriteArrayList<>();
        server = ServerBuilder.forPort(0).addService(new NotificationServiceGrpc.NotificationServiceImplBase() {
            @Override
            public void sendNotification(SendNotificationRequest r, StreamObserver<SendNotificationResponse> o) {
                received.add(r);
                o.onNext(SendNotificationResponse.newBuilder().setAccepted(true).setNotificationId("n1").build());
                o.onCompleted();
            }
        }).build().start();
        UUID tenant = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID key = UUID.randomUUID();

        boolean ok = clientFor(server.getPort(), Duration.ofSeconds(2))
                .send(tenant, "a@b.com", "Subject", "Body", request, key);

        assertThat(ok).isTrue();
        assertThat(received).singleElement().satisfies(r -> {
            assertThat(r.getTenantId()).isEqualTo(tenant.toString());
            assertThat(r.getRecipient()).isEqualTo("a@b.com");
            assertThat(r.getSubject()).isEqualTo("Subject");
            assertThat(r.getBody()).isEqualTo("Body");
            assertThat(r.getRequestId()).isEqualTo(request.toString());
            assertThat(r.getIdempotencyKey()).isEqualTo(key.toString());
        });
    }

    @Test
    void returnsFalseInsteadOfThrowingWhenServiceIsDown() throws Exception {
        // Grab a free port, then close it so nothing is listening there.
        int closedPort;
        try (var s = new java.net.ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }

        boolean ok = clientFor(closedPort, Duration.ofMillis(500))
                .send(UUID.randomUUID(), "a@b.com", "s", "b", UUID.randomUUID(), UUID.randomUUID());

        assertThat(ok).isFalse();
    }

    @Test
    void returnsFalseWhenServiceIsTooSlow() throws Exception {
        server = ServerBuilder.forPort(0).addService(new NotificationServiceGrpc.NotificationServiceImplBase() {
            @Override
            public void sendNotification(SendNotificationRequest r, StreamObserver<SendNotificationResponse> o) {
                // never answers within the deadline
            }
        }).build().start();

        boolean ok = clientFor(server.getPort(), Duration.ofMillis(200))
                .send(UUID.randomUUID(), "a@b.com", "s", "b", UUID.randomUUID(), UUID.randomUUID());

        assertThat(ok).isFalse();
    }
}

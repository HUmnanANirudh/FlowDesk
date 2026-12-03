package com.flowdesk.main.notification;

import com.flowdesk.notification.grpc.NotificationServiceGrpc;
import com.flowdesk.notification.grpc.SendNotificationRequest;
import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Calls the notification service's {@code SendNotification} RPC with a per-call deadline. */
public class GrpcNotificationClient implements NotificationClient {

    private static final Logger log = LoggerFactory.getLogger(GrpcNotificationClient.class);

    private final ManagedChannel channel;
    private final NotificationServiceGrpc.NotificationServiceBlockingStub stub;
    private final Duration timeout;

    public GrpcNotificationClient(ManagedChannel channel, Duration timeout) {
        this.channel = channel;
        this.stub = NotificationServiceGrpc.newBlockingStub(channel);
        this.timeout = timeout;
    }

    @Override
    public boolean send(UUID tenantId, String recipient, String subject, String body, UUID requestId,
                        UUID idempotencyKey) {
        try {
            var response = stub.withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS)
                    .sendNotification(SendNotificationRequest.newBuilder()
                            .setTenantId(tenantId.toString())
                            .setRecipient(recipient)
                            .setSubject(subject)
                            .setBody(body)
                            .setRequestId(requestId.toString())
                            .setIdempotencyKey(idempotencyKey.toString())
                            .build());
            return response.getAccepted();
        } catch (StatusRuntimeException e) {
            log.warn("Notification for request {} failed: {}", requestId, e.getStatus());
            return false;
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        channel.shutdown().awaitTermination(3, TimeUnit.SECONDS);
    }
}

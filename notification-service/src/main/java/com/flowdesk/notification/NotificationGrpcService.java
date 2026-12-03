package com.flowdesk.notification;

import com.flowdesk.notification.grpc.NotificationServiceGrpc;
import com.flowdesk.notification.grpc.SendNotificationRequest;
import com.flowdesk.notification.grpc.SendNotificationResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Implements the single {@code SendNotification} RPC.
 *
 * <p>Delivery is simulated by writing a structured log line; swapping in a real
 * e-mail/SMS provider only means replacing the body of {@link #deliver}.
 */
@Component
public class NotificationGrpcService extends NotificationServiceGrpc.NotificationServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(NotificationGrpcService.class);

    @Override
    public void sendNotification(SendNotificationRequest request,
                                 StreamObserver<SendNotificationResponse> responseObserver) {
        if (request.getRecipient().isBlank()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("recipient must not be blank").asRuntimeException());
            return;
        }
        if (request.getSubject().isBlank()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("subject must not be blank").asRuntimeException());
            return;
        }

        String notificationId = UUID.randomUUID().toString();
        deliver(notificationId, request);

        responseObserver.onNext(SendNotificationResponse.newBuilder()
                .setAccepted(true)
                .setNotificationId(notificationId)
                .build());
        responseObserver.onCompleted();
    }

    private void deliver(String notificationId, SendNotificationRequest request) {
        log.info("NOTIFICATION id={} tenant={} request={} to={} subject=\"{}\"",
                notificationId, request.getTenantId(), request.getRequestId(),
                request.getRecipient(), request.getSubject());
    }
}

package com.flowdesk.notification;

import com.flowdesk.notification.grpc.NotificationServiceGrpc;
import com.flowdesk.notification.grpc.SendNotificationRequest;
import com.flowdesk.notification.grpc.SendNotificationResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.LinkedHashMap;
import java.util.Map;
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

    /** Remembers recent idempotency keys so a retried call is acknowledged but not delivered twice. */
    private static final int MAX_REMEMBERED_KEYS = 10_000;
    private final Map<String, String> delivered = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_REMEMBERED_KEYS;
        }
    };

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

        String notificationId = registerOrFindDuplicate(request);
        if (notificationId == null) { // first time we see this key: deliver
            notificationId = UUID.randomUUID().toString();
            deliver(notificationId, request);
            remember(request, notificationId);
        } else {
            log.info("Duplicate delivery suppressed for idempotency key {}", request.getIdempotencyKey());
        }

        responseObserver.onNext(SendNotificationResponse.newBuilder()
                .setAccepted(true)
                .setNotificationId(notificationId)
                .build());
        responseObserver.onCompleted();
    }

    private synchronized String registerOrFindDuplicate(SendNotificationRequest request) {
        String key = request.getIdempotencyKey();
        return key.isBlank() ? null : delivered.get(key);
    }

    private synchronized void remember(SendNotificationRequest request, String notificationId) {
        if (!request.getIdempotencyKey().isBlank()) {
            delivered.put(request.getIdempotencyKey(), notificationId);
        }
    }

    private void deliver(String notificationId, SendNotificationRequest request) {
        log.info("NOTIFICATION id={} tenant={} request={} to={} subject=\"{}\"",
                notificationId, request.getTenantId(), request.getRequestId(),
                request.getRecipient(), request.getSubject());
    }
}

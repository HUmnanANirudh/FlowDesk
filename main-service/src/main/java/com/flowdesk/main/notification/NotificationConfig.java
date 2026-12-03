package com.flowdesk.main.notification;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class NotificationConfig {

    private static final Logger log = LoggerFactory.getLogger(NotificationConfig.class);

    @Bean
    @ConditionalOnProperty(name = "notification.enabled", havingValue = "true", matchIfMissing = true)
    NotificationClient grpcNotificationClient(NotificationProperties props) {
        // Channels connect lazily, so the main service starts even if notifications are down.
        ManagedChannel channel = ManagedChannelBuilder.forAddress(props.host(), props.port())
                .usePlaintext()
                .build();
        return new GrpcNotificationClient(channel, props.timeout());
    }

    @Bean
    @ConditionalOnProperty(name = "notification.enabled", havingValue = "false")
    NotificationClient noopNotificationClient() {
        return (tenantId, recipient, subject, body, requestId, key) -> {
            log.info("Notifications disabled; skipping '{}' to {}", subject, recipient);
            return false;
        };
    }
}

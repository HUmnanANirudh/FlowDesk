package com.flowdesk.main.notification;

import io.grpc.ManagedChannelBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class NotificationConfig {

    @Bean
    NotificationClient notificationClient(NotificationProperties props) {
        // The channel connects on first use, so the app starts even if the notification service is down.
        return new GrpcNotificationClient(
                ManagedChannelBuilder.forAddress(props.host(), props.port()).usePlaintext().build(),
                props.timeout());
    }
}

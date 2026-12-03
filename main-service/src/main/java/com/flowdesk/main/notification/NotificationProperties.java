package com.flowdesk.main.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code notification.*} — where the notification service's gRPC endpoint lives. */
@ConfigurationProperties("notification")
public record NotificationProperties(boolean enabled, String host, int port, Duration timeout) {
    public NotificationProperties {
        if (host == null) host = "localhost";
        if (port == 0) port = 9090;
        if (timeout == null) timeout = Duration.ofSeconds(2);
    }
}

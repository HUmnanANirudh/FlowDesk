package com.flowdesk.main;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class TestNotificationConfig {
    @Bean
    @Primary
    RecordingNotificationClient recordingNotificationClient() {
        return new RecordingNotificationClient();
    }
}

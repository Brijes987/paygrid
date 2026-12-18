package com.paygrid.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration
public class TestPublisherConfig {

    @Bean
    public RecordingPublisher recordingPublisher() {
        return new RecordingPublisher();
    }
}

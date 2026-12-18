package com.paygrid.outbox;

/** Where the relay sends events. Kafka in production, an in-memory recorder in tests. */
public interface EventPublisher {
    void publish(String topic, String key, String eventType, String payload) throws Exception;
}

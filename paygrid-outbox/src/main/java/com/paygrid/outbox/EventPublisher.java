package com.paygrid.outbox;

/** Where the relay sends events. Kafka in production, an in-memory recorder in tests. */
public interface EventPublisher {

    void publish(String topic, String key, String eventType, String payload) throws Exception;

    /**
     * Same, plus the W3C trace context saved with the event (may be null). Publishers that do not care about tracing
     * only implement the method above.
     */
    default void publish(String topic, String key, String eventType, String payload, String traceparent) throws Exception {
        publish(topic, key, eventType, payload);
    }
}

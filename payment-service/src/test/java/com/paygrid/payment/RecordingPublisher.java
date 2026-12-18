package com.paygrid.payment;

import com.paygrid.outbox.EventPublisher;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Stands in for Kafka in tests: remembers what was sent, and can pretend the broker is down. */
public class RecordingPublisher implements EventPublisher {

    public record Sent(String topic, String key, String eventType, String payload) {}

    public final List<Sent> sent = new CopyOnWriteArrayList<>();
    public volatile boolean failing;

    @Override
    public void publish(String topic, String key, String eventType, String payload) {
        if (failing) {
            throw new IllegalStateException("broker down");
        }
        sent.add(new Sent(topic, key, eventType, payload));
    }
}

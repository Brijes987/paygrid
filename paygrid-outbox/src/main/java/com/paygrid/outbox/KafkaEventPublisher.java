package com.paygrid.outbox;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Sends one event and WAITS for the broker's acknowledgement, so "published" really means "stored by Kafka". */
public class KafkaEventPublisher implements EventPublisher {

    public static final String EVENT_TYPE_HEADER = "event-type";
    /** Standard W3C header; Spring Kafka's listener observation reads it and continues the trace. */
    public static final String TRACEPARENT_HEADER = "traceparent";

    private final KafkaTemplate<String, String> kafka;

    public KafkaEventPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void publish(String topic, String key, String eventType, String payload) throws Exception {
        publish(topic, key, eventType, payload, null);
    }

    @Override
    public void publish(String topic, String key, String eventType, String payload, String traceparent) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
        record.headers().add(EVENT_TYPE_HEADER, eventType.getBytes(StandardCharsets.UTF_8));
        if (traceparent != null && !traceparent.isBlank()) {
            record.headers().add(TRACEPARENT_HEADER, traceparent.getBytes(StandardCharsets.UTF_8));
        }
        kafka.send(record).get(10, TimeUnit.SECONDS);
    }
}

package com.paygrid.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;

/**
 * Polls the outbox table and publishes pending events in order.
 * Delivery is AT LEAST ONCE: if the app dies after Kafka accepted an event but before it is marked published,
 * the event is sent again on restart. Consumers must therefore be idempotent (ours are).
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final EventPublisher publisher;

    public OutboxRelay(OutboxRepository repository, EventPublisher publisher) {
        this.repository = repository;
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${paygrid.outbox.poll-ms:500}")
    public void scheduledRun() {
        publishPending();
    }

    /** Publishes up to 50 pending events. Returns how many were sent. Stops at the first failure to keep order. */
    public int publishPending() {
        int sent = 0;
        for (OutboxEvent event : repository.findTop50ByPublishedAtIsNullOrderByIdAsc()) {
            try {
                publisher.publish(event.getTopic(), event.getEventKey(), event.getEventType(), event.getPayload());
            } catch (Exception e) {
                String message = String.valueOf(e);
                repository.recordFailure(event.getId(), message.length() > 500 ? message.substring(0, 500) : message);
                log.warn("Outbox event {} ({}) could not be published, will retry: {}",
                        event.getId(), event.getEventType(), message);
                return sent;
            }
            repository.markPublished(event.getId(), Instant.now());
            sent++;
        }
        return sent;
    }
}

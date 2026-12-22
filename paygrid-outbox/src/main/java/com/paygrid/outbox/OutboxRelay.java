package com.paygrid.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.function.BooleanSupplier;

/**
 * Polls the outbox table and publishes pending events in order.
 * Delivery is AT LEAST ONCE: if the app dies after Kafka accepted an event but before it is marked published,
 * the event is sent again on restart. Consumers must therefore be idempotent (ours are).
 *
 * With several copies of the service running, a {@link RelayLease} makes sure only one of them publishes at a time.
 */
public class OutboxRelay implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final EventPublisher publisher;
    private final RelayLease lease;   // null = always allowed to publish (single copy, or tests)

    public OutboxRelay(OutboxRepository repository, EventPublisher publisher) {
        this(repository, publisher, null);
    }

    public OutboxRelay(OutboxRepository repository, EventPublisher publisher, RelayLease lease) {
        this.repository = repository;
        this.publisher = publisher;
        this.lease = lease;
    }

    @Scheduled(fixedDelayString = "${paygrid.outbox.poll-ms:500}")
    public void scheduledRun() {
        if (lease == null) {
            publishBatch(() -> true);
        } else if (lease.tryAcquire()) {
            publishBatch(lease::tryAcquire);   // renewed before each event: a slow Kafka must not let the lease run out
        }
    }

    /** Publishes up to 50 pending events, ignoring the lease. Returns how many were sent. Used by tests and single copies. */
    public int publishPending() {
        return publishBatch(() -> true);
    }

    /** Stops at the first failure to keep order, and as soon as this copy no longer holds the lease. */
    private int publishBatch(BooleanSupplier stillAllowed) {
        int sent = 0;
        for (OutboxEvent event : repository.findTop50ByPublishedAtIsNullOrderByIdAsc()) {
            if (sent > 0 && !stillAllowed.getAsBoolean()) {
                return sent;
            }
            try {
                publisher.publish(event.getTopic(), event.getEventKey(), event.getEventType(), event.getPayload(),
                        event.getTraceparent());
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

    @Override
    public void destroy() {
        if (lease != null) {
            try {
                lease.release();
            } catch (Exception e) {
                log.debug("Could not release the outbox lease on shutdown: {}", e.toString());
            }
        }
    }
}

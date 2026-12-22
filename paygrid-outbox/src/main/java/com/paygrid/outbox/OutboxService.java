package com.paygrid.outbox;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records an event to be published. Propagation.MANDATORY is the whole point of the pattern:
 * this refuses to run outside a transaction, so an event can never be saved without the business change
 * (or the other way round) being part of the same atomic commit.
 * The current trace context is saved with the event, so the relay (a different thread, later) can hand it to Kafka.
 */
public class OutboxService {

    private final OutboxRepository repository;
    private final TraceparentSource traceparent;

    public OutboxService(OutboxRepository repository) {
        this(repository, () -> null);
    }

    public OutboxService(OutboxRepository repository, TraceparentSource traceparent) {
        this.repository = repository;
        this.traceparent = traceparent;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String key, String aggregateType, String aggregateId,
                    String eventType, String payload) {
        repository.save(new OutboxEvent(topic, key, aggregateType, aggregateId, eventType, payload, traceparent.current()));
    }
}

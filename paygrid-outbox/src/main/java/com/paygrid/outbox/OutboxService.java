package com.paygrid.outbox;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records an event to be published. Propagation.MANDATORY is the whole point of the pattern:
 * this refuses to run outside a transaction, so an event can never be saved without the business change
 * (or the other way round) being part of the same atomic commit.
 */
public class OutboxService {

    private final OutboxRepository repository;

    public OutboxService(OutboxRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String key, String aggregateType, String aggregateId,
                    String eventType, String payload) {
        repository.save(new OutboxEvent(topic, key, aggregateType, aggregateId, eventType, payload));
    }
}

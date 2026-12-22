package com.paygrid.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/**
 * Two numbers worth alerting on:
 *  - paygrid_outbox_pending: events saved but not yet in Kafka. Rises when Kafka is down or the relay is stuck.
 *  - paygrid_outbox_leader: 1 on the copy that currently publishes, 0 on the others. Exactly one copy should show 1.
 */
public class OutboxMetrics implements MeterBinder {

    private final OutboxRepository repository;
    private final RelayLease lease;   // may be null

    public OutboxMetrics(OutboxRepository repository, RelayLease lease) {
        this.repository = repository;
        this.lease = lease;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("paygrid.outbox.pending", repository, OutboxRepository::countByPublishedAtIsNull)
                .description("Outbox events not yet published to Kafka")
                .register(registry);
        if (lease != null) {
            Gauge.builder("paygrid.outbox.leader", lease, l -> l.isLeader() ? 1 : 0)
                    .description("1 if this copy currently holds the outbox publishing lease")
                    .register(registry);
        }
    }
}

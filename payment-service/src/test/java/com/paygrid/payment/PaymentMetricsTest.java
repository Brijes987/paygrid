package com.paygrid.payment;

import com.paygrid.outbox.OutboxMetrics;
import com.paygrid.outbox.OutboxRepository;
import com.paygrid.payment.risk.RiskDecision;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestPublisherConfig.class)
class PaymentMetricsTest {

    @Autowired PaymentService service;
    @Autowired PaymentMetrics metrics;
    @Autowired OutboxMetrics outboxMetrics;
    @Autowired OutboxRepository outbox;

    private double transitions(String from, String to) {
        Counter c = metrics.registry().find("paygrid.payments.transitions").tags("from", from, "to", to).counter();
        return c == null ? 0 : c.count();
    }

    private double fraud(RiskDecision decision) {
        Counter c = metrics.registry().find("paygrid.fraud.decisions").tag("decision", decision.name()).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    void everyStatusChangeIsCountedOnceItIsCommitted() {
        double created = transitions("CREATED", "AUTHORIZED");
        double captured = transitions("AUTHORIZED", "CAPTURED");
        double allowed = fraud(RiskDecision.ALLOW);
        UUID merchant = UUID.randomUUID();

        UUID id = service.create(merchant, "m-" + UUID.randomUUID(), 12_000, "INR", "metrics").payment().getId();
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);
        service.transition(merchant, id, PaymentStatus.CAPTURED, null);

        assertEquals(created + 1, transitions("CREATED", "AUTHORIZED"));
        assertEquals(captured + 1, transitions("AUTHORIZED", "CAPTURED"));
        assertEquals(allowed + 1, fraud(RiskDecision.ALLOW), "the fraud verdict is counted too");
    }

    @Test
    void aFailedChangeIsNotCounted() {
        double before = transitions("CREATED", "CAPTURED");
        UUID merchant = UUID.randomUUID();
        UUID id = service.create(merchant, "m-" + UUID.randomUUID(), 12_000, "INR", "metrics").payment().getId();

        assertThrows(RuntimeException.class, () -> service.transition(merchant, id, PaymentStatus.CAPTURED, null),
                "CREATED cannot jump straight to CAPTURED");

        assertEquals(before, transitions("CREATED", "CAPTURED"));
    }

    @Test
    void theOutboxGaugesReportPendingEventsAndLeadership() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        outboxMetrics.bindTo(registry);

        Gauge pending = registry.find("paygrid.outbox.pending").gauge();
        assertNotNull(pending);
        assertEquals(outbox.countByPublishedAtIsNull(), (long) pending.value());
        assertNotNull(registry.find("paygrid.outbox.leader").gauge(), "leadership is reported as 0 or 1");
    }
}

package com.paygrid.payment;

import com.paygrid.outbox.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** The trace context saved with an event reaches Kafka's headers, so one trace can follow a payment across services. */
@SpringBootTest
@Import(TestPublisherConfig.class)
class OutboxTraceTest {

    private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    @Autowired OutboxRepository outbox;
    @Autowired OutboxRelay springRelay;
    @Autowired RecordingPublisher recording;
    @Autowired PlatformTransactionManager txManager;

    @Test
    void theTraceContextIsSavedWithTheEventAndHandedToThePublisher() {
        while (springRelay.publishPending() > 0) {
            // flush leftovers from other tests
        }
        OutboxService service = new OutboxService(outbox, () -> TRACEPARENT);
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                service.add("trace.test", "k", "Test", "trace-agg", "TraceEvent", "{}"));

        OutboxEvent saved = outbox.findByAggregateIdOrderByIdAsc("trace-agg").get(0);
        assertEquals(TRACEPARENT, saved.getTraceparent());

        List<String> seen = new CopyOnWriteArrayList<>();
        OutboxRelay relay = new OutboxRelay(outbox, new EventPublisher() {
            @Override public void publish(String topic, String key, String type, String payload) {
                seen.add("NO-TRACE");
            }
            @Override public void publish(String topic, String key, String type, String payload, String traceparent) {
                seen.add(traceparent);
            }
        });
        relay.publishPending();

        assertEquals(List.of(TRACEPARENT), seen);
    }

    @Test
    void anEventWithoutATraceStillWorks() {
        OutboxService service = new OutboxService(outbox);   // no tracing configured
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                service.add("trace.test", "k", "Test", "no-trace-agg", "TraceEvent", "{}"));

        assertNull(outbox.findByAggregateIdOrderByIdAsc("no-trace-agg").get(0).getTraceparent());
        List<String> none = new ArrayList<>();
        new OutboxRelay(outbox, new EventPublisher() {
            @Override public void publish(String topic, String key, String type, String payload) {
                none.add("sent");
            }
        }).publishPending();
        assertFalse(none.isEmpty(), "events without a trace are published normally");
    }

    @Test
    void traceparentIsFormattedAccordingToTheW3cSpec() {
        assertEquals(TRACEPARENT, Traceparent.format("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", true));
        assertEquals("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-00",
                Traceparent.format("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", false));
        assertEquals("00-0000000000000000" + "8448eb211c80319c-b7ad6b7169203331-01",
                Traceparent.format("8448eb211c80319c", "b7ad6b7169203331", true), "short trace ids are padded");
        assertNull(Traceparent.format(null, "b7ad6b7169203331", true));
        assertNull(Traceparent.format("not-hex-not-hex-not-hex-not-hex!", "b7ad6b7169203331", true));
        assertNull(Traceparent.format("0af7651916cd43dd8448eb211c80319c", "short", true));
    }
}

package com.paygrid.payment;

import com.paygrid.outbox.OutboxEvent;
import com.paygrid.outbox.OutboxRelay;
import com.paygrid.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestPublisherConfig.class)
class PaymentOutboxTest {

    @Autowired PaymentService service;
    @Autowired OutboxRepository outbox;
    @Autowired OutboxRelay relay;
    @Autowired RecordingPublisher publisher;

    private UUID capturedPayment(UUID merchant) {
        UUID id = service.create(merchant, "k-" + UUID.randomUUID(), 25_000, "INR", "outbox test").payment().getId();
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);
        service.transition(merchant, id, PaymentStatus.CAPTURED, null);
        return id;
    }

    private List<OutboxEvent> eventsOf(UUID paymentId) {
        return outbox.findByAggregateIdOrderByIdAsc(paymentId.toString());
    }

    /** Other tests also leave pending events behind; flush them so this test sees only its own. */
    private void drain() {
        publisher.failing = false;
        while (relay.publishPending() > 0) {
            // keep going until nothing is pending
        }
    }

    @Test
    void capturingWritesExactlyOneOutboxEventAlongsideTheStatusChange() {
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        List<OutboxEvent> events = eventsOf(id);
        assertEquals(1, events.size(), "authorize emits nothing, capture emits one event");
        OutboxEvent e = events.get(0);
        assertEquals("PaymentCaptured", e.getEventType());
        assertEquals("payment.events", e.getTopic());
        assertEquals(id.toString(), e.getEventKey());
        assertTrue(e.getPayload().contains(id.toString()));
        assertTrue(e.getPayload().contains("25000"));
        assertNull(e.getPublishedAt(), "not published until the relay runs");
    }

    @Test
    void anIllegalTransitionEmitsNothing() {
        UUID merchant = UUID.randomUUID();
        UUID id = service.create(merchant, "k-" + UUID.randomUUID(), 100, "INR", null).payment().getId();

        assertThrows(Exception.class, () -> service.transition(merchant, id, PaymentStatus.CAPTURED, null));
        assertTrue(eventsOf(id).isEmpty());
    }

    @Test
    void relayPublishesPendingEventsAndMarksThemPublished() {
        drain();
        publisher.sent.clear();
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        assertEquals(1, relay.publishPending());

        assertEquals(1, publisher.sent.size());
        RecordingPublisher.Sent sent = publisher.sent.get(0);
        assertEquals("payment.events", sent.topic());
        assertEquals(id.toString(), sent.key());
        assertEquals("PaymentCaptured", sent.eventType());
        assertNotNull(eventsOf(id).get(0).getPublishedAt());

        assertEquals(0, relay.publishPending(), "nothing left to publish");
        assertEquals(1, publisher.sent.size(), "and nothing is sent twice");
    }

    @Test
    void whenTheBrokerIsDownTheEventStaysPendingAndIsRetriedLater() {
        drain();
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        publisher.failing = true;
        assertEquals(0, relay.publishPending());
        OutboxEvent afterFailure = eventsOf(id).get(0);
        assertNull(afterFailure.getPublishedAt());
        assertEquals(1, afterFailure.getAttempts());
        assertNotNull(afterFailure.getLastError());

        publisher.failing = false;
        assertEquals(1, relay.publishPending(), "the broker is back: the very same event goes out");
        assertNotNull(eventsOf(id).get(0).getPublishedAt());
    }

    @Test
    void concurrentCapturesLeaveExactlyOneEvent() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = service.create(merchant, "k-" + UUID.randomUUID(), 5_000, "INR", "race").payment().getId();
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CyclicBarrier startTogether = new CyclicBarrier(threads);
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                startTogether.await();
                try {
                    service.transition(merchant, id, PaymentStatus.CAPTURED, null);
                    return true;
                } catch (Exception loser) {
                    return false;
                }
            }));
        }
        int wins = 0;
        for (Future<Boolean> f : futures) {
            if (f.get(30, TimeUnit.SECONDS)) wins++;
        }
        pool.shutdown();

        assertEquals(1, wins);
        assertEquals(1, eventsOf(id).size(),
                "events written by losing transactions must have been rolled back with them");
    }
}

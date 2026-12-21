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

    /** Every outbox row of this payment: one PaymentStatusChanged per transition, plus PaymentCaptured. */
    private List<OutboxEvent> allEventsOf(UUID paymentId) {
        return outbox.findByAggregateIdOrderByIdAsc(paymentId.toString());
    }

    private List<OutboxEvent> eventsOf(UUID paymentId) {
        return allEventsOf(paymentId).stream().filter(e -> e.getEventType().equals("PaymentCaptured")).toList();
    }

    private List<OutboxEvent> statusEventsOf(UUID paymentId) {
        return allEventsOf(paymentId).stream().filter(e -> e.getEventType().equals("PaymentStatusChanged")).toList();
    }

    /** Other tests also leave pending events behind; flush them so this test sees only its own. */
    private void drain() {
        publisher.failing = false;
        while (relay.publishPending() > 0) {
            // keep going until nothing is pending
        }
    }

    @Test
    void capturingWritesExactlyOneCapturedEventAlongsideTheStatusChange() {
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        List<OutboxEvent> events = eventsOf(id);
        assertEquals(1, events.size(), "capture emits exactly one PaymentCaptured event");
        OutboxEvent e = events.get(0);
        assertEquals("PaymentCaptured", e.getEventType());
        assertEquals("payment.events", e.getTopic());
        assertEquals(id.toString(), e.getEventKey());
        assertTrue(e.getPayload().contains(id.toString()));
        assertTrue(e.getPayload().contains("25000"));
        assertNull(e.getPublishedAt(), "not published until the relay runs");
    }

    @Test
    void everyTransitionAnnouncesItselfOnThePaymentStatusTopic() {
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        List<OutboxEvent> status = statusEventsOf(id);
        assertEquals(2, status.size(), "one event for AUTHORIZED, one for CAPTURED");
        assertTrue(status.stream().allMatch(e -> e.getTopic().equals("payment.status")));
        assertTrue(status.stream().allMatch(e -> e.getEventKey().equals(id.toString())));
        assertTrue(status.get(0).getPayload().contains("payment.authorized"));
        assertTrue(status.get(1).getPayload().contains("payment.captured"));
        assertTrue(status.get(1).getPayload().contains("25000"));
    }

    @Test
    void anIllegalTransitionEmitsNothing() {
        UUID merchant = UUID.randomUUID();
        UUID id = service.create(merchant, "k-" + UUID.randomUUID(), 100, "INR", null).payment().getId();

        assertThrows(Exception.class, () -> service.transition(merchant, id, PaymentStatus.CAPTURED, null));
        assertTrue(allEventsOf(id).isEmpty());
    }

    @Test
    void relayPublishesPendingEventsAndMarksThemPublished() {
        drain();
        publisher.sent.clear();
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        assertEquals(3, relay.publishPending(), "authorized + captured status events, and PaymentCaptured");

        assertEquals(3, publisher.sent.size());
        RecordingPublisher.Sent captured = publisher.sent.stream()
                .filter(x -> x.eventType().equals("PaymentCaptured")).findFirst().orElseThrow();
        assertEquals("payment.events", captured.topic());
        assertEquals(id.toString(), captured.key());
        assertEquals(2, publisher.sent.stream().filter(x -> x.topic().equals("payment.status")).count());
        assertTrue(allEventsOf(id).stream().allMatch(e -> e.getPublishedAt() != null));

        assertEquals(0, relay.publishPending(), "nothing left to publish");
        assertEquals(3, publisher.sent.size(), "and nothing is sent twice");
    }

    @Test
    void whenTheBrokerIsDownTheEventStaysPendingAndIsRetriedLater() {
        drain();
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);

        publisher.failing = true;
        assertEquals(0, relay.publishPending());
        OutboxEvent afterFailure = allEventsOf(id).get(0);
        assertNull(afterFailure.getPublishedAt());
        assertEquals(1, afterFailure.getAttempts());
        assertNotNull(afterFailure.getLastError());

        publisher.failing = false;
        assertEquals(3, relay.publishPending(), "the broker is back: the very same events go out");
        assertTrue(allEventsOf(id).stream().allMatch(e -> e.getPublishedAt() != null));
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
        assertEquals(2, statusEventsOf(id).size(), "exactly one AUTHORIZED and one CAPTURED status event");
    }
}

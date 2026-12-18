package com.paygrid.payment;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The tests that matter most for a payments system: what happens when requests race.
 */
@SpringBootTest
class PaymentConcurrencyTest {

    private static final int THREADS = 6;

    @Autowired PaymentService service;
    @Autowired PaymentRepository payments;
    @Autowired PaymentEventRepository events;

    @Test
    void onlyOneOfManyConcurrentCapturesWins() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = service.create(merchant, "race-capture", 10_000, "INR", "race").payment().getId();
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CyclicBarrier startTogether = new CyclicBarrier(THREADS);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            results.add(pool.submit(() -> {
                startTogether.await();
                try {
                    service.transition(merchant, id, PaymentStatus.CAPTURED, null);
                    return true;
                } catch (Exception expectedLoser) {
                    // either INVALID_TRANSITION (saw the committed result) or an optimistic-lock failure
                    return false;
                }
            }));
        }
        int wins = 0;
        for (Future<Boolean> f : results) {
            if (f.get(30, TimeUnit.SECONDS)) wins++;
        }
        pool.shutdown();

        assertEquals(1, wins, "exactly one capture must succeed");
        assertEquals(PaymentStatus.CAPTURED, service.get(merchant, id).getStatus());
        assertEquals(1, events.countByPaymentIdAndToStatus(id, PaymentStatus.CAPTURED),
                "the audit trail must contain exactly one CAPTURED event");
    }

    @Test
    void concurrentDuplicateCreatesProduceExactlyOnePayment() throws Exception {
        UUID merchant = UUID.randomUUID();

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CyclicBarrier startTogether = new CyclicBarrier(THREADS);
        List<Future<PaymentService.Result>> results = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            results.add(pool.submit(() -> {
                startTogether.await();
                return service.create(merchant, "race-create", 2_500, "INR", "same request");
            }));
        }
        Set<UUID> ids = new HashSet<>();
        int created = 0;
        for (Future<PaymentService.Result> f : results) {
            PaymentService.Result r = f.get(30, TimeUnit.SECONDS);
            ids.add(r.payment().getId());
            if (!r.replayed()) created++;
        }
        pool.shutdown();

        assertEquals(1, ids.size(), "every caller must get the same payment id");
        assertEquals(1, created, "exactly one caller creates; the rest are replays");
        assertEquals(1, payments.findByMerchantId(merchant, PageRequest.of(0, 10)).getTotalElements());
    }
}

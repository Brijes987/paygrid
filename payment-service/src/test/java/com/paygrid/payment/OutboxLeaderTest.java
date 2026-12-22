package com.paygrid.payment;

import com.paygrid.outbox.OutboxRelay;
import com.paygrid.outbox.OutboxRepository;
import com.paygrid.outbox.OutboxService;
import com.paygrid.outbox.RelayLease;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Several copies of the service can run at once. Their outbox relays must not publish the same event twice or
 * out of order, so only the holder of a database lease publishes.
 */
@SpringBootTest
@Import(TestPublisherConfig.class)
class OutboxLeaderTest {

    private static final Duration TTL = Duration.ofSeconds(10);

    @Autowired OutboxRepository outbox;
    @Autowired OutboxService outboxService;
    @Autowired OutboxRelay springRelay;
    @Autowired RecordingPublisher publisher;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    private final MutableClock clock = new MutableClock();
    private RelayLease copyA;
    private RelayLease copyB;

    @BeforeEach
    void freshStart() {
        publisher.failing = false;
        while (springRelay.publishPending() > 0) {
            // flush events other tests left behind
        }
        publisher.sent.clear();
        jdbc.update("UPDATE outbox_relay_lease SET owner = 'none', expires_at = ?",
                OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        copyA = new RelayLease(jdbc, TTL, "copy-A", clock);
        copyB = new RelayLease(jdbc, TTL, "copy-B", clock);
    }

    private void addEvents(int from, int toExclusive) {
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            for (int i = from; i < toExclusive; i++) {
                outboxService.add("lease.test", "k" + (i % 5), "Test", "agg" + (i % 5), "TestEvent", "{\"n\":" + i + "}");
            }
        });
    }

    private List<Integer> publishedNumbers() {
        List<Integer> numbers = new ArrayList<>();
        for (var sent : publisher.sent) {
            if (sent.topic().equals("lease.test")) {
                numbers.add(Integer.parseInt(sent.payload().replaceAll("\\D", "")));
            }
        }
        return numbers;
    }

    @Test
    void onlyOneCopyHoldsTheLeaseAtATime() {
        assertTrue(copyA.tryAcquire());
        assertFalse(copyB.tryAcquire(), "A holds the lease, so B must wait");
        assertTrue(copyA.tryAcquire(), "the holder can renew");
        assertTrue(copyA.isLeader());
        assertFalse(copyB.isLeader());
    }

    @Test
    void anExpiredLeaseCanBeTakenOver() {
        assertTrue(copyA.tryAcquire());
        clock.advance(TTL.plusSeconds(1));       // A "crashed" and stopped renewing

        assertTrue(copyB.tryAcquire(), "B takes over once the lease has expired");
        assertFalse(copyA.tryAcquire(), "A is no longer the leader");
    }

    @Test
    void releasingHandsOverAtOnce() {
        assertTrue(copyA.tryAcquire());
        copyA.release();

        assertTrue(copyB.tryAcquire(), "no waiting for expiry after a clean shutdown");
    }

    @Test
    void twoCopiesPublishEveryEventExactlyOnceAndInOrder() throws Exception {
        addEvents(0, 120);
        OutboxRelay relayA = new OutboxRelay(outbox, publisher, copyA);
        OutboxRelay relayB = new OutboxRelay(outbox, publisher, copyB);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier together = new CyclicBarrier(2);
        List<Future<?>> runs = new ArrayList<>();
        for (OutboxRelay relay : List.of(relayA, relayB)) {
            runs.add(pool.submit(() -> {
                together.await();
                for (int i = 0; i < 10; i++) {
                    relay.scheduledRun();
                }
                return null;
            }));
        }
        for (Future<?> f : runs) {
            f.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        List<Integer> numbers = publishedNumbers();
        assertEquals(120, numbers.size(), "every event published, none twice");
        for (int i = 0; i < numbers.size(); i++) {
            assertEquals(i, numbers.get(i), "published in the order they were saved");
        }
        assertTrue(copyA.isLeader() ^ copyB.isLeader(), "exactly one copy is the leader");
    }

    @Test
    void anotherCopyTakesOverWhenTheLeaderShutsDown() {
        addEvents(0, 3);
        OutboxRelay relayA = new OutboxRelay(outbox, publisher, copyA);
        OutboxRelay relayB = new OutboxRelay(outbox, publisher, copyB);
        relayA.scheduledRun();
        assertEquals(3, publishedNumbers().size());

        addEvents(3, 6);
        relayB.scheduledRun();
        assertEquals(3, publishedNumbers().size(), "B waits while A is the leader");

        relayA.destroy();                       // what happens on a rolling update
        relayB.scheduledRun();
        assertEquals(List.of(0, 1, 2, 3, 4, 5), publishedNumbers());
    }

    @Test
    void aSlowLeaderStopsPublishingOnceItsLeaseIsTakenOver() {
        addEvents(0, 6);
        AtomicInteger calls = new AtomicInteger();
        List<Integer> sentByA = new ArrayList<>();
        // A's Kafka is so slow that during the third event its lease expires and B takes over
        OutboxRelay relayA = new OutboxRelay(outbox, (topic, key, type, payload) -> {
            sentByA.add(Integer.parseInt(payload.replaceAll("\\D", "")));
            if (calls.incrementAndGet() == 3) {
                clock.advance(TTL.plusSeconds(1));
                assertTrue(copyB.tryAcquire());
            }
        }, copyA);

        relayA.scheduledRun();

        assertEquals(List.of(0, 1, 2), sentByA, "A stopped as soon as it noticed it had lost the lease");
        new OutboxRelay(outbox, publisher, copyB).scheduledRun();
        assertEquals(List.of(3, 4, 5), publishedNumbers(), "B continued exactly where A stopped");
    }
}

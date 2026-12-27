package com.paygrid.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.events.LedgerPostingFailedEvent;
import com.paygrid.outbox.EventPublisher;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * payment-service with a real PostgreSQL and a real Kafka broker: events really reach Kafka in order, and the
 * ledger's answer really comes back and drives the saga (including the compensating refund).
 */
@SpringBootTest
@ContextConfiguration(initializers = PostgresKafkaInitializer.class)
class PaymentKafkaIT {

    @Autowired PaymentService service;
    @Autowired EventPublisher publisher;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    /** Other tests in the same database may leave the lease held (the lease test uses a fake clock in 2030). */
    @BeforeEach
    void releaseAnyLease() {
        jdbc.update("UPDATE outbox_relay_lease SET owner = 'none', expires_at = ?",
                OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
    }

    private UUID capturedPayment(UUID merchant) {
        UUID id = service.create(merchant, "it-" + UUID.randomUUID(), 25_000, "INR", "kafka it").payment().getId();
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);
        service.transition(merchant, id, PaymentStatus.CAPTURED, null);
        return id;
    }

    @Test
    void aCapturedPaymentReachesKafkaWithItsEventTypeAndInOrder() {
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);
        String key = id.toString();

        try (KafkaProbe probe = new KafkaProbe("payment.events", "payment.status")) {
            List<ConsumerRecord<String, String>> mine = KafkaProbe.forKey(probe.awaitUntil(records -> {
                var m = KafkaProbe.forKey(records, key);
                return m.stream().anyMatch(r -> r.topic().equals("payment.events"))
                        && m.stream().anyMatch(r -> r.topic().equals("payment.status") && r.value().contains("payment.captured"));
            }, Duration.ofSeconds(60)), key);

            ConsumerRecord<String, String> captured = mine.stream().filter(r -> r.topic().equals("payment.events")).findFirst().orElseThrow();
            assertEquals("PaymentCaptured", KafkaProbe.header(captured, "event-type"));
            assertTrue(captured.value().contains("25000"));

            List<String> statusOrder = mine.stream().filter(r -> r.topic().equals("payment.status")).map(ConsumerRecord::value).toList();
            int authorized = indexOfContaining(statusOrder, "payment.authorized");
            int capturedAt = indexOfContaining(statusOrder, "payment.captured");
            assertTrue(authorized >= 0 && capturedAt > authorized, "AUTHORIZED must come before CAPTURED: " + statusOrder);
        }
    }

    @Test
    void theTraceparentHeaderSurvivesTheRealBroker() throws Exception {
        String key = UUID.randomUUID().toString();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        publisher.publish("payment.events", key, "TraceProbe", "{}", traceparent);

        try (KafkaProbe probe = new KafkaProbe("payment.events")) {
            var mine = KafkaProbe.forKey(probe.awaitUntil(r -> !KafkaProbe.forKey(r, key).isEmpty(), Duration.ofSeconds(30)), key);
            assertEquals(traceparent, KafkaProbe.header(mine.get(0), "traceparent"));
            assertEquals("TraceProbe", KafkaProbe.header(mine.get(0), "event-type"));
        }
    }

    @Test
    void aLedgerFailureArrivingOverKafkaRefundsThePaymentExactlyOnce() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = capturedPayment(merchant);
        String failure = mapper.writeValueAsString(new LedgerPostingFailedEvent(id, merchant, "CAPTURE_LIMIT_EXCEEDED"));

        // Kafka delivers at least once: send the same failure three times
        for (int i = 0; i < 3; i++) {
            publisher.publish("ledger.events", id.toString(), "LedgerPostingFailed", failure);
        }

        await().atMost(Duration.ofSeconds(60)).untilAsserted(
                () -> assertEquals(PaymentStatus.REFUNDED, service.get(merchant, id).getStatus()));
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            long refunds = service.history(merchant, id).stream().filter(e -> e.getToStatus() == PaymentStatus.REFUNDED).count();
            assertEquals(1, refunds, "one refund entry, however many times the event arrived");
        });
    }

    private static int indexOfContaining(List<String> values, String text) {
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).contains(text)) {
                return i;
            }
        }
        return -1;
    }
}

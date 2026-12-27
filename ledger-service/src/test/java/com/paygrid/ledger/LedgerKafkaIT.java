package com.paygrid.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.events.PaymentCapturedEvent;
import com.paygrid.outbox.OutboxRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ContextConfiguration;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * ledger-service with a real PostgreSQL and a real Kafka broker, driven only by messages on payment.events,
 * the way payment-service drives it in production.
 */
@SpringBootTest
@ContextConfiguration(initializers = PostgresKafkaInitializer.class)
class LedgerKafkaIT {

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired AccountService accounts;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    /** Other tests in the same database may leave the lease held (the lease test uses a fake clock in 2030). */
    @BeforeEach
    void releaseAnyLease() {
        jdbc.update("UPDATE outbox_relay_lease SET owner = 'none', expires_at = ?",
                OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
    }

    private void send(String key, String eventType, String payload) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>("payment.events", key, payload);
        record.headers().add("event-type", eventType.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();
    }

    private long merchantBalance(UUID merchantId) {
        return accounts.getByCode("MERCHANT:" + merchantId + ":PAYABLE:INR").getBalance();
    }

    @Test
    void aCaptureDeliveredThreeTimesIsBookedOnceAndAnnouncedOnce() throws Exception {
        UUID paymentId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        String payload = mapper.writeValueAsString(new PaymentCapturedEvent(paymentId, merchantId, 49_900, "INR"));

        for (int i = 0; i < 3; i++) {
            send(paymentId.toString(), "PaymentCaptured", payload);
        }

        // booked (49900 minus the 2% fee of 998), and it stays that way while the duplicates are processed
        await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(60)).ignoreExceptions()
                .untilAsserted(() -> assertEquals(48_902, merchantBalance(merchantId)));
        assertEquals(1, outbox.findByAggregateIdOrderByIdAsc(paymentId.toString()).size(), "one LedgerPosted, not three");

        try (KafkaProbe probe = new KafkaProbe("ledger.events")) {
            var mine = KafkaProbe.forKey(probe.awaitUntil(
                    r -> !KafkaProbe.forKey(r, paymentId.toString()).isEmpty(), Duration.ofSeconds(60)), paymentId.toString());
            assertEquals(1, mine.size(), "exactly one message on ledger.events for this payment");
            assertEquals("LedgerPosted", KafkaProbe.header(mine.get(0), "event-type"));
        }
    }

    @Test
    void aCaptureOverTheLimitIsAnnouncedAsFailedOnKafkaAndNothingIsBooked() throws Exception {
        UUID paymentId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        send(paymentId.toString(), "PaymentCaptured",
                mapper.writeValueAsString(new PaymentCapturedEvent(paymentId, merchantId, 20_000_000, "INR")));

        try (KafkaProbe probe = new KafkaProbe("ledger.events")) {
            var mine = KafkaProbe.forKey(probe.awaitUntil(
                    r -> !KafkaProbe.forKey(r, paymentId.toString()).isEmpty(), Duration.ofSeconds(60)), paymentId.toString());
            assertEquals("LedgerPostingFailed", KafkaProbe.header(mine.get(0), "event-type"));
            assertTrue(mine.get(0).value().contains("CAPTURE_LIMIT_EXCEEDED"));
        }
        assertThrows(com.paygrid.common.PayGridException.class, () -> merchantBalance(merchantId));
    }

    @Test
    void aMessageThatCanNeverBeProcessedEndsUpOnTheDeadLetterTopic() throws Exception {
        String key = UUID.randomUUID().toString();
        send(key, "PaymentCaptured", "this is not json");

        // three retries one second apart, then the message is parked on payment.events.DLT
        try (KafkaProbe probe = new KafkaProbe("payment.events.DLT")) {
            List<ConsumerRecord<String, String>> mine = KafkaProbe.forKey(probe.awaitUntil(
                    r -> !KafkaProbe.forKey(r, key).isEmpty(), Duration.ofSeconds(90)), key);
            assertEquals("this is not json", mine.get(0).value());
        }
    }
}

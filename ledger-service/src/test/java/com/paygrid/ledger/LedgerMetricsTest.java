package com.paygrid.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.events.PaymentCapturedEvent;
import io.micrometer.core.instrument.Counter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class LedgerMetricsTest {

    @Autowired PaymentEventHandler handler;
    @Autowired LedgerMetrics metrics;
    @Autowired ObjectMapper mapper;

    private double count(String name, String... tags) {
        Counter c = metrics.registry().find(name).tags(tags).counter();
        return c == null ? 0 : c.count();
    }

    private String captured(UUID paymentId, UUID merchantId, long amount) throws Exception {
        return mapper.writeValueAsString(new PaymentCapturedEvent(paymentId, merchantId, amount, "INR"));
    }

    @Test
    void aRedeliveredCaptureIsCountedOnlyOnce() throws Exception {
        double posted = count("paygrid.ledger.postings", "type", "capture", "result", "posted");
        double amount = count("paygrid.ledger.captured.amount");
        String payload = captured(UUID.randomUUID(), UUID.randomUUID(), 40_000);

        handler.handle("PaymentCaptured", payload);
        handler.handle("PaymentCaptured", payload);   // Kafka delivered it twice

        assertEquals(posted + 1, count("paygrid.ledger.postings", "type", "capture", "result", "posted"));
        assertEquals(amount + 40_000, count("paygrid.ledger.captured.amount"));
    }

    @Test
    void aRejectedCaptureIsCountedAsRejected() throws Exception {
        double rejected = count("paygrid.ledger.postings", "type", "capture", "result", "rejected");
        double amount = count("paygrid.ledger.captured.amount");

        handler.handle("PaymentCaptured", captured(UUID.randomUUID(), UUID.randomUUID(), 20_000_000));   // over the limit

        assertEquals(rejected + 1, count("paygrid.ledger.postings", "type", "capture", "result", "rejected"));
        assertEquals(amount, count("paygrid.ledger.captured.amount"), "rejected money is not counted as captured");
    }
}

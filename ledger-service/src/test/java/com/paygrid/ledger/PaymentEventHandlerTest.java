package com.paygrid.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.PayGridException;
import com.paygrid.common.events.PaymentCapturedEvent;
import com.paygrid.outbox.OutboxEvent;
import com.paygrid.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentEventHandlerTest {

    @Autowired PaymentEventHandler handler;
    @Autowired AccountService accounts;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper mapper;

    private String captured(UUID paymentId, UUID merchantId, long amount) throws Exception {
        return mapper.writeValueAsString(new PaymentCapturedEvent(paymentId, merchantId, amount, "INR"));
    }

    private long merchantBalance(UUID merchantId) {
        return accounts.getByCode("MERCHANT:" + merchantId + ":PAYABLE:INR").getBalance();
    }

    private List<OutboxEvent> eventsOf(UUID paymentId) {
        return outbox.findByAggregateIdOrderByIdAsc(paymentId.toString());
    }

    @Test
    void aCapturedPaymentIsBookedAndLedgerPostedIsAnnounced() throws Exception {
        UUID paymentId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();

        handler.handle("PaymentCaptured", captured(paymentId, merchantId, 49_900));

        assertEquals(48_902, merchantBalance(merchantId), "49900 minus the 2% fee of 998");
        List<OutboxEvent> events = eventsOf(paymentId);
        assertEquals(1, events.size());
        assertEquals("LedgerPosted", events.get(0).getEventType());
        assertEquals("ledger.events", events.get(0).getTopic());
        assertEquals(paymentId.toString(), events.get(0).getEventKey());
        assertTrue(events.get(0).getPayload().contains("ledgerTransactionId"));
    }

    @Test
    void aRedeliveredEventNeitherDoubleBooksNorAnnouncesTwice() throws Exception {
        UUID paymentId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        String payload = captured(paymentId, merchantId, 49_900);

        handler.handle("PaymentCaptured", payload);
        handler.handle("PaymentCaptured", payload);
        handler.handle("PaymentCaptured", payload);

        assertEquals(48_902, merchantBalance(merchantId), "booked once, not three times");
        assertEquals(1, eventsOf(paymentId).size(), "one LedgerPosted event, not three");
    }

    @Test
    void aCaptureOverTheLimitIsRejectedAndAnnouncedAsFailed() throws Exception {
        UUID paymentId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();

        handler.handle("PaymentCaptured", captured(paymentId, merchantId, 20_000_000));

        List<OutboxEvent> events = eventsOf(paymentId);
        assertEquals(1, events.size());
        assertEquals("LedgerPostingFailed", events.get(0).getEventType());
        assertTrue(events.get(0).getPayload().contains("CAPTURE_LIMIT_EXCEEDED"));

        PayGridException ex = assertThrows(PayGridException.class,
                () -> accounts.getByCode("MERCHANT:" + merchantId + ":PAYABLE:INR"));
        assertEquals("NOT_FOUND", ex.code(), "nothing was booked for the rejected capture");
    }

    @Test
    void otherEventTypesAreIgnored() {
        assertDoesNotThrow(() -> handler.handle("PaymentRefunded", "{}"));
    }

    @Test
    void malformedEventsAreRejectedSoTheyCanBeDeadLettered() {
        assertThrows(IllegalArgumentException.class, () -> handler.handle("PaymentCaptured", "not json"));
    }
}

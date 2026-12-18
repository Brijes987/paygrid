package com.paygrid.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.events.LedgerPostedEvent;
import com.paygrid.common.events.LedgerPostingFailedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentSagaTest {

    @Autowired PaymentService service;
    @Autowired LedgerEventHandler handler;
    @Autowired PaymentEventRepository events;
    @Autowired ObjectMapper mapper;

    private UUID payment(UUID merchant, PaymentStatus upTo) {
        UUID id = service.create(merchant, "k-" + UUID.randomUUID(), 30_000, "INR", "saga").payment().getId();
        if (upTo == PaymentStatus.AUTHORIZED || upTo == PaymentStatus.CAPTURED) {
            service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);
        }
        if (upTo == PaymentStatus.CAPTURED) {
            service.transition(merchant, id, PaymentStatus.CAPTURED, null);
        }
        return id;
    }

    @Test
    void ledgerFailureRefundsTheCapturedPayment() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = payment(merchant, PaymentStatus.CAPTURED);
        String payload = mapper.writeValueAsString(new LedgerPostingFailedEvent(id, merchant, "CAPTURE_LIMIT_EXCEEDED"));

        handler.handle("LedgerPostingFailed", payload);

        assertEquals(PaymentStatus.REFUNDED, service.get(merchant, id).getStatus());
        var trail = service.history(merchant, id);
        PaymentEvent last = trail.get(trail.size() - 1);
        assertEquals(PaymentStatus.REFUNDED, last.getToStatus());
        assertTrue(last.getReason().startsWith("compensation:"));
        assertTrue(last.getReason().contains("CAPTURE_LIMIT_EXCEEDED"));
    }

    @Test
    void aRedeliveredFailureEventDoesNotCompensateTwice() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = payment(merchant, PaymentStatus.CAPTURED);
        String payload = mapper.writeValueAsString(new LedgerPostingFailedEvent(id, merchant, "limit"));

        handler.handle("LedgerPostingFailed", payload);
        int trailSize = service.history(merchant, id).size();
        assertDoesNotThrow(() -> handler.handle("LedgerPostingFailed", payload));

        assertEquals(PaymentStatus.REFUNDED, service.get(merchant, id).getStatus());
        assertEquals(trailSize, service.history(merchant, id).size(), "no second refund entry");
    }

    @Test
    void compensationLeavesPaymentsAloneThatAreNotCaptured() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = payment(merchant, PaymentStatus.AUTHORIZED);
        String payload = mapper.writeValueAsString(new LedgerPostingFailedEvent(id, merchant, "limit"));

        handler.handle("LedgerPostingFailed", payload);

        assertEquals(PaymentStatus.AUTHORIZED, service.get(merchant, id).getStatus());
    }

    @Test
    void ledgerPostedIsRecordedOnceEvenIfDeliveredTwice() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID id = payment(merchant, PaymentStatus.CAPTURED);
        UUID ledgerTx = UUID.randomUUID();
        String payload = mapper.writeValueAsString(new LedgerPostedEvent(id, merchant, ledgerTx));

        handler.handle("LedgerPosted", payload);
        handler.handle("LedgerPosted", payload);

        assertEquals(PaymentStatus.CAPTURED, service.get(merchant, id).getStatus(), "status is untouched");
        assertTrue(events.existsByPaymentIdAndReason(id, "ledger posted: " + ledgerTx));
        long entries = service.history(merchant, id).stream()
                .filter(e -> e.getReason() != null && e.getReason().equals("ledger posted: " + ledgerTx)).count();
        assertEquals(1, entries);
    }

    @Test
    void unknownEventTypesAndUnknownPaymentsAreIgnored() throws Exception {
        assertDoesNotThrow(() -> handler.handle("SomethingElse", "{}"));
        String payload = mapper.writeValueAsString(
                new LedgerPostingFailedEvent(UUID.randomUUID(), UUID.randomUUID(), "x"));
        assertDoesNotThrow(() -> handler.handle("LedgerPostingFailed", payload));
    }

    @Test
    void malformedEventsAreRejectedSoTheyCanBeDeadLettered() {
        assertThrows(IllegalArgumentException.class, () -> handler.handle("LedgerPosted", "not json"));
    }
}

package com.paygrid.payment;

import com.paygrid.common.PayGridException;
import com.paygrid.outbox.OutboxEvent;
import com.paygrid.outbox.OutboxRepository;
import com.paygrid.payment.risk.RiskDecision;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Fraud rules wired into the authorize step, against a real (in-memory) database. */
@SpringBootTest
@Import(TestPublisherConfig.class)
class PaymentRiskTest {

    @Autowired PaymentService service;
    @Autowired OutboxRepository outbox;

    private UUID create(UUID merchant, long amount) {
        return service.create(merchant, "k-" + UUID.randomUUID(), amount, "INR", "risk test").payment().getId();
    }

    @Test
    void anOrdinaryPaymentIsAuthorizedWithAnAllowVerdict() {
        UUID merchant = UUID.randomUUID();
        UUID id = create(merchant, 25_000);

        Payment p = service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        assertEquals(PaymentStatus.AUTHORIZED, p.getStatus());
        var risk = service.riskOf(merchant, id);
        assertEquals(RiskDecision.ALLOW, risk.assessment().getDecision());
        assertEquals(0, risk.assessment().getScore());
        assertTrue(risk.hits().isEmpty());
    }

    @Test
    void aVeryLargePaymentIsFlaggedForReviewButStillAuthorized() {
        UUID merchant = UUID.randomUUID();
        UUID id = create(merchant, 6_000_000);

        Payment p = service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        assertEquals(PaymentStatus.AUTHORIZED, p.getStatus());
        var risk = service.riskOf(merchant, id);
        assertEquals(RiskDecision.REVIEW, risk.assessment().getDecision());
        assertEquals(40, risk.assessment().getScore());
        assertEquals("HIGH_AMOUNT", risk.hits().get(0).code());
    }

    @Test
    void aHugePaymentFromAMerchantWithSmallHistoryIsDeclined() {
        UUID merchant = UUID.randomUUID();
        for (int i = 0; i < 6; i++) {
            create(merchant, 1_000);
        }
        UUID id = create(merchant, 6_000_000);

        Payment p = service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        assertEquals(PaymentStatus.FAILED, p.getStatus(), "asked for AUTHORIZED, the fraud rules turned it into FAILED");
        assertTrue(p.getFailureReason().startsWith("fraud declined: score 75"), p.getFailureReason());
        assertTrue(p.getFailureReason().contains("HIGH_AMOUNT"));
        assertTrue(p.getFailureReason().contains("AMOUNT_SPIKE"));

        var risk = service.riskOf(merchant, id);
        assertEquals(RiskDecision.DECLINE, risk.assessment().getDecision());
        assertEquals(2, risk.hits().size());

        var trail = service.history(merchant, id);
        PaymentEvent last = trail.get(trail.size() - 1);
        assertEquals(PaymentStatus.CREATED, last.getFromStatus());
        assertEquals(PaymentStatus.FAILED, last.getToStatus());
    }

    @Test
    void aDeclinedPaymentCanNeverBeCaptured() {
        UUID merchant = UUID.randomUUID();
        for (int i = 0; i < 6; i++) {
            create(merchant, 1_000);
        }
        UUID id = create(merchant, 6_000_000);
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        PayGridException e = assertThrows(PayGridException.class,
                () -> service.transition(merchant, id, PaymentStatus.CAPTURED, null));
        assertEquals("INVALID_TRANSITION", e.code());
    }

    @Test
    void aDeclineIsAnnouncedAsPaymentFailed() {
        UUID merchant = UUID.randomUUID();
        for (int i = 0; i < 6; i++) {
            create(merchant, 1_000);
        }
        UUID id = create(merchant, 6_000_000);
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);

        List<OutboxEvent> events = outbox.findByAggregateIdOrderByIdAsc(id.toString());
        assertEquals(1, events.size(), "one status event, and no PaymentCaptured: the ledger must never hear of it");
        OutboxEvent e = events.get(0);
        assertEquals("payment.status", e.getTopic());
        assertTrue(e.getPayload().contains("payment.failed"));
        assertTrue(e.getPayload().contains("fraud declined"));
    }

    @Test
    void aBurstOfPaymentsIsFlaggedAsVelocity() {
        UUID merchant = UUID.randomUUID();
        UUID last = null;
        for (int i = 0; i < 30; i++) {
            last = create(merchant, 100);
        }

        Payment p = service.transition(merchant, last, PaymentStatus.AUTHORIZED, null);

        assertEquals(PaymentStatus.AUTHORIZED, p.getStatus(), "velocity alone only flags the payment");
        var risk = service.riskOf(merchant, last);
        assertEquals(RiskDecision.REVIEW, risk.assessment().getDecision());
        assertEquals("VELOCITY", risk.hits().get(0).code());
    }

    @Test
    void thereIsNoVerdictBeforeAuthorization() {
        UUID merchant = UUID.randomUUID();
        UUID id = create(merchant, 100);
        PayGridException e = assertThrows(PayGridException.class, () -> service.riskOf(merchant, id));
        assertEquals("NOT_FOUND", e.code());
    }

    @Test
    void anotherMerchantCannotReadTheVerdict() {
        UUID merchant = UUID.randomUUID();
        UUID id = create(merchant, 100);
        service.transition(merchant, id, PaymentStatus.AUTHORIZED, null);
        assertThrows(PayGridException.class, () -> service.riskOf(UUID.randomUUID(), id));
    }
}

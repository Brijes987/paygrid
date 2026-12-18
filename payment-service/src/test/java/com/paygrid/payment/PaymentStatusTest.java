package com.paygrid.payment;

import org.junit.jupiter.api.Test;

import static com.paygrid.payment.PaymentStatus.*;
import static org.junit.jupiter.api.Assertions.*;

class PaymentStatusTest {

    @Test
    void happyPathTransitionsAreAllowed() {
        assertTrue(CREATED.canTransitionTo(AUTHORIZED));
        assertTrue(AUTHORIZED.canTransitionTo(CAPTURED));
        assertTrue(CAPTURED.canTransitionTo(REFUNDED));
        assertTrue(CREATED.canTransitionTo(FAILED));
        assertTrue(AUTHORIZED.canTransitionTo(FAILED));
    }

    @Test
    void terminalStatesAllowNothing() {
        for (PaymentStatus next : values()) {
            assertFalse(FAILED.canTransitionTo(next), "FAILED -> " + next);
            assertFalse(REFUNDED.canTransitionTo(next), "REFUNDED -> " + next);
        }
        assertTrue(FAILED.isTerminal());
        assertTrue(REFUNDED.isTerminal());
        assertFalse(CAPTURED.isTerminal());
    }

    @Test
    void skippingStepsAndSelfTransitionsAreRejected() {
        assertFalse(CREATED.canTransitionTo(CAPTURED));
        assertFalse(CREATED.canTransitionTo(REFUNDED));
        assertFalse(AUTHORIZED.canTransitionTo(REFUNDED));
        assertFalse(CAPTURED.canTransitionTo(FAILED));
        for (PaymentStatus s : values()) {
            assertFalse(s.canTransitionTo(s), s + " -> itself");
        }
    }
}

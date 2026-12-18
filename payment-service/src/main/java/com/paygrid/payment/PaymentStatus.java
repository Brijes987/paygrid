package com.paygrid.payment;

/**
 * Payment lifecycle. The legal transitions live here, in one place:
 *
 * CREATED --> AUTHORIZED --> CAPTURED --> REFUNDED
 *    |            |
 *    +--> FAILED <+
 */
public enum PaymentStatus {
    CREATED, AUTHORIZED, CAPTURED, FAILED, REFUNDED;

    public boolean canTransitionTo(PaymentStatus next) {
        return switch (this) {
            case CREATED -> next == AUTHORIZED || next == FAILED;
            case AUTHORIZED -> next == CAPTURED || next == FAILED;
            case CAPTURED -> next == REFUNDED;
            case FAILED, REFUNDED -> false;
        };
    }

    public boolean isTerminal() {
        return this == FAILED || this == REFUNDED;
    }
}

package com.paygrid.payment;

import com.paygrid.payment.risk.RiskDecision;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Business metrics, as opposed to the technical ones Spring provides. Counted only AFTER the database transaction
 * commits, so a rolled-back change never shows up on the dashboard.
 */
@Component
public class PaymentMetrics {

    private final MeterRegistry registry;

    public PaymentMetrics(ObjectProvider<MeterRegistry> registry) {
        this.registry = registry.getIfAvailable(SimpleMeterRegistry::new);
    }

    /** One payment moved from one status to another (paygrid_payments_transitions_total). */
    public void transition(PaymentStatus from, PaymentStatus to) {
        afterCommit(() -> registry.counter("paygrid.payments.transitions", "from", from.name(), "to", to.name()).increment());
    }

    /** The fraud engine's verdict on an authorization (paygrid_fraud_decisions_total). */
    public void fraudDecision(RiskDecision decision) {
        afterCommit(() -> registry.counter("paygrid.fraud.decisions", "decision", decision.name()).increment());
    }

    public MeterRegistry registry() {
        return registry;
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}

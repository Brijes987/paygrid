package com.paygrid.ledger;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Business metrics for the ledger (paygrid_ledger_postings_total, paygrid_ledger_captured_amount_total). */
@Component
public class LedgerMetrics {

    private final MeterRegistry registry;

    public LedgerMetrics(ObjectProvider<MeterRegistry> registry) {
        this.registry = registry.getIfAvailable(SimpleMeterRegistry::new);
    }

    /** result is "posted" or "rejected". */
    public void capture(String result, long amount) {
        registry.counter("paygrid.ledger.postings", "type", "capture", "result", result).increment();
        if ("posted".equals(result)) {
            registry.counter("paygrid.ledger.captured.amount").increment(amount);   // minor units
        }
    }

    public MeterRegistry registry() {
        return registry;
    }
}

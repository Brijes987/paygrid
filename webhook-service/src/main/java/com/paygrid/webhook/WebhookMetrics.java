package com.paygrid.webhook;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Counts delivery attempts by outcome (paygrid_webhook_attempts_total): delivered, retry or failed (gave up). */
@Component
public class WebhookMetrics {

    private final MeterRegistry registry;

    public WebhookMetrics(ObjectProvider<MeterRegistry> registry) {
        this.registry = registry.getIfAvailable(SimpleMeterRegistry::new);
    }

    public void attempt(String result) {
        registry.counter("paygrid.webhook.attempts", "result", result).increment();
    }

    public MeterRegistry registry() {
        return registry;
    }
}

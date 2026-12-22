package com.paygrid.webhook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Delivers due webhooks. Safe to run on several instances at once: each delivery is claimed with a lease before it is
 * attempted, and the network call happens OUTSIDE any database transaction, so a slow merchant never holds a
 * connection from the pool.
 *
 * Retries use the configured delays (10s, 30s, 2m, 10m, 1h, 6h by default); after the last one the delivery is parked
 * as FAILED and the merchant can ask for a redelivery through the API.
 */
@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);
    private static final int BATCH = 50;

    private final WebhookDeliveryRepository deliveries;
    private final WebhookEndpointRepository endpoints;
    private final WebhookSender sender;
    private final WebhookProperties props;
    private final TransactionTemplate tx;
    private final WebhookMetrics metrics;

    public WebhookDispatcher(WebhookDeliveryRepository deliveries, WebhookEndpointRepository endpoints,
                             WebhookSender sender, WebhookProperties props, PlatformTransactionManager txManager,
                             WebhookMetrics metrics) {
        this.metrics = metrics;
        this.deliveries = deliveries;
        this.endpoints = endpoints;
        this.sender = sender;
        this.props = props;
        this.tx = new TransactionTemplate(txManager);
    }

    @Scheduled(fixedDelayString = "${paygrid.webhook.poll-ms:1000}")
    void tick() {
        try {
            dispatchDue();
        } catch (RuntimeException e) {
            log.error("webhook dispatch cycle failed", e);
        }
    }

    /** One pass: attempt every delivery that is due. Returns how many attempts were made. */
    public int dispatchDue() {
        Instant now = Instant.now();
        List<WebhookDelivery> due = deliveries.findDue(DeliveryStatus.PENDING, now, PageRequest.of(0, BATCH));
        Instant lease = now.plus(props.timeout().multipliedBy(2)).plusSeconds(10);
        int attempted = 0;
        for (WebhookDelivery candidate : due) {
            if (deliveries.claim(candidate.getId(), DeliveryStatus.PENDING, now, lease) == 1) {
                attempt(candidate.getId());
                attempted++;
            }
        }
        return attempted;
    }

    private void attempt(UUID deliveryId) {
        WebhookDelivery delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null) {
            return;
        }
        WebhookEndpoint endpoint = endpoints.findById(delivery.getEndpointId()).orElse(null);
        WebhookSender.Result result = (endpoint == null || !endpoint.isActive())
                ? new WebhookSender.Result(false, null, "endpoint is disabled")
                : sender.send(endpoint, delivery);

        tx.executeWithoutResult(status -> {
            WebhookDelivery fresh = deliveries.findById(deliveryId).orElseThrow();
            if (result.success()) {
                fresh.recordSuccess(result.statusCode());
                metrics.attempt("delivered");
                log.info("webhook {} delivered ({}), attempt {}", fresh.getEventType(), result.statusCode(),
                        fresh.getAttempts());
            } else {
                int attemptNumber = fresh.getAttempts() + 1;
                boolean giveUp = attemptNumber >= props.maxAttempts() || endpoint == null || !endpoint.isActive();
                Instant next = giveUp ? null : Instant.now().plus(props.retryDelays().get(attemptNumber - 1));
                fresh.recordFailure(result.statusCode(), result.error(), next);
                metrics.attempt(giveUp ? "failed" : "retry");
                log.warn("webhook {} attempt {} failed ({}){}", fresh.getEventType(), attemptNumber, result.error(),
                        giveUp ? ", giving up" : ", will retry");
            }
            deliveries.save(fresh);
        });
    }
}

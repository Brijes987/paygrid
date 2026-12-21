package com.paygrid.webhook;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.paygrid.common.events.PaymentStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns one payment status event into one pending delivery per active endpoint of the merchant.
 * Idempotent: Kafka may hand us the same event twice, and (endpoint, event) is unique.
 */
@Service
public class PaymentStatusHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentStatusHandler.class);

    private final WebhookEndpointRepository endpoints;
    private final WebhookDeliveryRepository deliveries;
    private final ObjectMapper mapper;

    public PaymentStatusHandler(WebhookEndpointRepository endpoints, WebhookDeliveryRepository deliveries,
                                ObjectMapper mapper) {
        this.endpoints = endpoints;
        this.deliveries = deliveries;
        this.mapper = mapper;
    }

    /** @return how many deliveries were created */
    @Transactional
    public int handle(String eventJson) {
        PaymentStatusChangedEvent event;
        try {
            event = mapper.readValue(eventJson, PaymentStatusChangedEvent.class);
        } catch (JsonProcessingException e) {
            // not retryable: the Kafka error handler will park it on the dead-letter topic
            throw new IllegalArgumentException("Unreadable payment status event", e);
        }
        String body = body(event);
        int created = 0;
        for (WebhookEndpoint endpoint : endpoints.findByMerchantIdAndActiveTrue(event.merchantId())) {
            if (deliveries.existsByEndpointIdAndEventId(endpoint.getId(), event.eventId())) {
                continue;
            }
            deliveries.save(new WebhookDelivery(endpoint.getId(), event.merchantId(), event.eventId(),
                    event.type(), body));
            created++;
        }
        log.info("event {} for payment {}: {} webhook deliveries queued", event.type(), event.paymentId(), created);
        return created;
    }

    /** The JSON a merchant receives. */
    private String body(PaymentStatusChangedEvent e) {
        ObjectNode root = mapper.createObjectNode();
        root.put("id", e.eventId().toString());
        root.put("type", e.type());
        root.put("createdAt", e.occurredAt().toString());
        ObjectNode data = root.putObject("data");
        data.put("paymentId", e.paymentId().toString());
        data.put("status", e.status());
        data.put("amount", e.amount());
        data.put("currency", e.currency());
        if (e.reason() == null) {
            data.putNull("reason");
        } else {
            data.put("reason", e.reason());
        }
        try {
            return mapper.writeValueAsString(root);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}

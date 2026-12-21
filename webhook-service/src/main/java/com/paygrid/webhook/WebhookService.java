package com.paygrid.webhook;

import com.paygrid.common.PayGridException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class WebhookService {

    static final int MAX_ACTIVE_ENDPOINTS = 5;

    private final WebhookEndpointRepository endpoints;
    private final WebhookDeliveryRepository deliveries;
    private final TargetUrlValidator validator;
    private final SecureRandom random = new SecureRandom();

    public WebhookService(WebhookEndpointRepository endpoints, WebhookDeliveryRepository deliveries,
                          TargetUrlValidator validator) {
        this.endpoints = endpoints;
        this.deliveries = deliveries;
        this.validator = validator;
    }

    @Transactional
    public WebhookEndpoint createEndpoint(UUID merchantId, String url) {
        validator.validate(url);
        if (endpoints.countByMerchantIdAndActiveTrue(merchantId) >= MAX_ACTIVE_ENDPOINTS) {
            throw PayGridException.conflict("ENDPOINT_LIMIT_REACHED",
                    "At most " + MAX_ACTIVE_ENDPOINTS + " active webhook endpoints per merchant");
        }
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String secret = "whsec_" + HexFormat.of().formatHex(bytes);
        return endpoints.save(new WebhookEndpoint(merchantId, url, secret));
    }

    @Transactional(readOnly = true)
    public List<WebhookEndpoint> listEndpoints(UUID merchantId) {
        return endpoints.findByMerchantIdOrderByCreatedAtDesc(merchantId);
    }

    @Transactional
    public WebhookEndpoint deactivate(UUID merchantId, UUID endpointId) {
        WebhookEndpoint endpoint = endpoints.findByIdAndMerchantId(endpointId, merchantId)
                .orElseThrow(() -> PayGridException.notFound("Webhook endpoint"));
        endpoint.deactivate();
        return endpoint;
    }

    @Transactional(readOnly = true)
    public List<WebhookDelivery> listDeliveries(UUID merchantId, DeliveryStatus status, int size) {
        var page = PageRequest.of(0, Math.min(Math.max(size, 1), 100));
        return status == null
                ? deliveries.findByMerchantIdOrderByCreatedAtDesc(merchantId, page)
                : deliveries.findByMerchantIdAndStatusOrderByCreatedAtDesc(merchantId, status, page);
    }

    /** Puts a delivery that gave up back in the queue. */
    @Transactional
    public WebhookDelivery redeliver(UUID merchantId, UUID deliveryId) {
        WebhookDelivery delivery = deliveries.findByIdAndMerchantId(deliveryId, merchantId)
                .orElseThrow(() -> PayGridException.notFound("Webhook delivery"));
        if (delivery.getStatus() != DeliveryStatus.FAILED) {
            throw PayGridException.conflict("NOT_REDELIVERABLE",
                    "Only failed deliveries can be redelivered; this one is " + delivery.getStatus());
        }
        WebhookEndpoint endpoint = endpoints.findById(delivery.getEndpointId()).orElse(null);
        if (endpoint == null || !endpoint.isActive()) {
            throw PayGridException.conflict("ENDPOINT_INACTIVE", "The endpoint for this delivery is no longer active");
        }
        delivery.requeue();
        return delivery;
    }
}

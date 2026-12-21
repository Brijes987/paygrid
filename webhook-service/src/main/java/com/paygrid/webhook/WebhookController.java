package com.paygrid.webhook;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Merchant identity comes from the X-Merchant-Id header, which the API gateway sets after checking the API key. */
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    public record CreateEndpointRequest(@NotBlank @Size(max = 500) String url) {}

    public record EndpointView(UUID id, String url, boolean active, Instant createdAt) {
        static EndpointView of(WebhookEndpoint e) {
            return new EndpointView(e.getId(), e.getUrl(), e.isActive(), e.getCreatedAt());
        }
    }

    /** The only response that ever contains the signing secret. */
    public record EndpointCreated(UUID id, String url, boolean active, String secret, Instant createdAt) {
        static EndpointCreated of(WebhookEndpoint e) {
            return new EndpointCreated(e.getId(), e.getUrl(), e.isActive(), e.getSecret(), e.getCreatedAt());
        }
    }

    public record DeliveryView(UUID id, UUID endpointId, UUID eventId, String eventType, DeliveryStatus status,
                               int attempts, Instant nextAttemptAt, Integer lastStatusCode, String lastError,
                               Instant createdAt, Instant deliveredAt) {
        static DeliveryView of(WebhookDelivery d) {
            return new DeliveryView(d.getId(), d.getEndpointId(), d.getEventId(), d.getEventType(), d.getStatus(),
                    d.getAttempts(), d.getNextAttemptAt(), d.getLastStatusCode(), d.getLastError(),
                    d.getCreatedAt(), d.getDeliveredAt());
        }
    }

    private final WebhookService service;

    public WebhookController(WebhookService service) {
        this.service = service;
    }

    @PostMapping("/endpoints")
    @ResponseStatus(HttpStatus.CREATED)
    public EndpointCreated createEndpoint(@RequestHeader("X-Merchant-Id") UUID merchantId,
                                          @Valid @RequestBody CreateEndpointRequest req) {
        return EndpointCreated.of(service.createEndpoint(merchantId, req.url()));
    }

    @GetMapping("/endpoints")
    public List<EndpointView> endpoints(@RequestHeader("X-Merchant-Id") UUID merchantId) {
        return service.listEndpoints(merchantId).stream().map(EndpointView::of).toList();
    }

    @DeleteMapping("/endpoints/{id}")
    public EndpointView deactivate(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return EndpointView.of(service.deactivate(merchantId, id));
    }

    @GetMapping("/deliveries")
    public List<DeliveryView> deliveries(@RequestHeader("X-Merchant-Id") UUID merchantId,
                                         @RequestParam(required = false) DeliveryStatus status,
                                         @RequestParam(defaultValue = "50") int size) {
        return service.listDeliveries(merchantId, status, size).stream().map(DeliveryView::of).toList();
    }

    @PostMapping("/deliveries/{id}/redeliver")
    public DeliveryView redeliver(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return DeliveryView.of(service.redeliver(merchantId, id));
    }
}

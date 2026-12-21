package com.paygrid.webhook;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_deliveries")
public class WebhookDelivery {

    @Id
    private UUID id;

    @Column(name = "endpoint_id", nullable = false)
    private UUID endpointId;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 50)
    private String eventType;

    /** The exact JSON body that is sent (and signed) on every attempt. */
    @Column(nullable = false, length = 4000)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private DeliveryStatus status = DeliveryStatus.PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = Instant.now();

    /** Lease: while in the future, one dispatcher owns this delivery and others skip it. */
    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_status_code")
    private Integer lastStatusCode;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    protected WebhookDelivery() {}

    public WebhookDelivery(UUID endpointId, UUID merchantId, UUID eventId, String eventType, String payload) {
        this.id = UUID.randomUUID();
        this.endpointId = endpointId;
        this.merchantId = merchantId;
        this.eventId = eventId;
        this.eventType = eventType;
        this.payload = payload;
    }

    public void recordSuccess(int statusCode) {
        attempts++;
        status = DeliveryStatus.DELIVERED;
        lastStatusCode = statusCode;
        lastError = null;
        deliveredAt = Instant.now();
        lockedUntil = null;
    }

    /** @param nextAttempt when to try again, or null to give up */
    public void recordFailure(Integer statusCode, String error, Instant nextAttempt) {
        attempts++;
        lastStatusCode = statusCode;
        lastError = error == null ? null : (error.length() > 500 ? error.substring(0, 500) : error);
        lockedUntil = null;
        if (nextAttempt == null) {
            status = DeliveryStatus.FAILED;
        } else {
            nextAttemptAt = nextAttempt;
        }
    }

    /** Manual redelivery of a delivery that gave up: start over. */
    public void requeue() {
        status = DeliveryStatus.PENDING;
        attempts = 0;
        nextAttemptAt = Instant.now();
        lockedUntil = null;
        lastError = null;
        lastStatusCode = null;
    }

    public UUID getId() { return id; }
    public UUID getEndpointId() { return endpointId; }
    public UUID getMerchantId() { return merchantId; }
    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public DeliveryStatus getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public Instant getLockedUntil() { return lockedUntil; }
    public Integer getLastStatusCode() { return lastStatusCode; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
}

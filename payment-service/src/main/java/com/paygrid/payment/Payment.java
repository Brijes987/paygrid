package com.paygrid.payment;

import com.paygrid.common.PayGridException;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    /** Amount in minor units (paise / cents). Never use floating point for money. */
    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status = PaymentStatus.CREATED;

    private String description;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    /** Fingerprint of the original request, to detect an idempotency key reused with a different body. */
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    /** Optimistic lock: two concurrent updates to the same payment cannot both win. */
    @Version
    private Long version;

    protected Payment() {}

    public Payment(UUID merchantId, long amount, String currency, String description,
                   String idempotencyKey, String requestHash) {
        this.id = UUID.randomUUID();
        this.merchantId = merchantId;
        this.amount = amount;
        this.currency = currency;
        this.description = description;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
    }

    public void transitionTo(PaymentStatus next, String reason) {
        if (!status.canTransitionTo(next)) {
            throw PayGridException.conflict("INVALID_TRANSITION",
                    "Cannot move payment from " + status + " to " + next);
        }
        this.status = next;
        if (next == PaymentStatus.FAILED) {
            this.failureReason = reason;
        }
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public long getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public PaymentStatus getStatus() { return status; }
    public String getDescription() { return description; }
    public String getFailureReason() { return failureReason; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}

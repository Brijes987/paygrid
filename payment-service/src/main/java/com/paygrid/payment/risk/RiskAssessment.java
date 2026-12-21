package com.paygrid.payment.risk;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "risk_assessments")
public class RiskAssessment {

    @Id
    private UUID id;

    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(nullable = false)
    private int score;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RiskDecision decision;

    /** The rules that fired, as a JSON array. */
    @Column(nullable = false, length = 1000)
    private String hits;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected RiskAssessment() {}

    public RiskAssessment(UUID paymentId, UUID merchantId, int score, RiskDecision decision, String hits) {
        this.id = UUID.randomUUID();
        this.paymentId = paymentId;
        this.merchantId = merchantId;
        this.score = score;
        this.decision = decision;
        this.hits = hits;
    }

    public UUID getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public UUID getMerchantId() { return merchantId; }
    public int getScore() { return score; }
    public RiskDecision getDecision() { return decision; }
    public String getHits() { return hits; }
    public Instant getCreatedAt() { return createdAt; }
}

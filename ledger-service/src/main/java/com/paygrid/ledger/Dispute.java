package com.paygrid.ledger;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A chargeback: the cardholder's bank asks for money back on a captured payment. */
@Entity
@Table(name = "disputes")
public class Dispute {

    @Id
    private UUID id;

    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DisputeReason reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DisputeStatus status = DisputeStatus.NEEDS_RESPONSE;

    @Column(length = 2000)
    private String evidence;

    @Column(name = "held_from_payable", nullable = false)
    private long heldFromPayable;

    @Column(name = "held_from_receivable", nullable = false)
    private long heldFromReceivable;

    /** Unique while set: at most one open dispute per payment. Cleared when the dispute closes. */
    @Column(name = "open_key", length = 40, unique = true)
    private String openKey;

    @Column(name = "hold_transaction_id")
    private UUID holdTransactionId;

    @Column(name = "close_transaction_id")
    private UUID closeTransactionId;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt = Instant.now();

    @Column(name = "evidence_at")
    private Instant evidenceAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Version
    private Long version;

    protected Dispute() {}

    public Dispute(UUID id, UUID paymentId, UUID merchantId, String currency, long amount, DisputeReason reason,
                   long heldFromPayable, long heldFromReceivable, UUID holdTransactionId) {
        this.id = id;
        this.paymentId = paymentId;
        this.merchantId = merchantId;
        this.currency = currency;
        this.amount = amount;
        this.reason = reason;
        this.heldFromPayable = heldFromPayable;
        this.heldFromReceivable = heldFromReceivable;
        this.holdTransactionId = holdTransactionId;
        this.openKey = paymentId.toString();
    }

    public void submitEvidence(String text) {
        this.evidence = text;
        this.evidenceAt = Instant.now();
        this.status = DisputeStatus.UNDER_REVIEW;
    }

    public void close(DisputeStatus outcome, UUID closeTransactionId) {
        this.status = outcome;
        this.closeTransactionId = closeTransactionId;
        this.closedAt = Instant.now();
        this.openKey = null;
    }

    public UUID getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public UUID getMerchantId() { return merchantId; }
    public String getCurrency() { return currency; }
    public long getAmount() { return amount; }
    public DisputeReason getReason() { return reason; }
    public DisputeStatus getStatus() { return status; }
    public String getEvidence() { return evidence; }
    public long getHeldFromPayable() { return heldFromPayable; }
    public long getHeldFromReceivable() { return heldFromReceivable; }
    public UUID getHoldTransactionId() { return holdTransactionId; }
    public UUID getCloseTransactionId() { return closeTransactionId; }
    public Instant getOpenedAt() { return openedAt; }
    public Instant getEvidenceAt() { return evidenceAt; }
    public Instant getClosedAt() { return closedAt; }
}

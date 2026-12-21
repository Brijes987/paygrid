package com.paygrid.settlement;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "payouts")
public class Payout {

    @Id
    private UUID id;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "settlement_date", nullable = false)
    private LocalDate settlementDate;

    /** Fixed when the payout is created. Later captures do not change it; they go into the next day's payout. */
    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PayoutStatus status = PayoutStatus.PENDING;

    @Column(name = "ledger_transaction_id")
    private UUID ledgerTransactionId;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Version
    private Long version;

    protected Payout() {}

    public Payout(UUID merchantId, String currency, LocalDate settlementDate, long amount) {
        this.id = UUID.randomUUID();
        this.merchantId = merchantId;
        this.currency = currency;
        this.settlementDate = settlementDate;
        this.amount = amount;
    }

    public void markBooked(UUID transactionId) {
        this.status = PayoutStatus.BOOKED;
        this.ledgerTransactionId = transactionId;
        this.failureReason = null;
        touch();
    }

    public void markFailed(String reason) {
        this.status = PayoutStatus.FAILED;
        this.failureReason = reason != null && reason.length() > 250 ? reason.substring(0, 250) : reason;
        touch();
    }

    public void markSent() {
        this.status = PayoutStatus.SENT;
        this.sentAt = Instant.now();
        touch();
    }

    public void markSettled() {
        this.status = PayoutStatus.SETTLED;
        this.settledAt = Instant.now();
        touch();
    }

    private void touch() { this.updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public String getCurrency() { return currency; }
    public LocalDate getSettlementDate() { return settlementDate; }
    public long getAmount() { return amount; }
    public PayoutStatus getStatus() { return status; }
    public UUID getLedgerTransactionId() { return ledgerTransactionId; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getSentAt() { return sentAt; }
    public Instant getSettledAt() { return settledAt; }
}

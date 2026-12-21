package com.paygrid.settlement;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "reconciliation_items")
public class ReconciliationItem {

    @Id
    private UUID id;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ItemType type;

    @Column(nullable = false, length = 100)
    private String reference;

    @Column(name = "payout_id")
    private UUID payoutId;

    @Column(name = "expected_amount")
    private Long expectedAmount;

    @Column(name = "actual_amount")
    private Long actualAmount;

    @Column(length = 3)
    private String currency;

    @Column(length = 255)
    private String detail;

    protected ReconciliationItem() {}

    public ReconciliationItem(UUID runId, ItemType type, String reference, UUID payoutId,
                              Long expectedAmount, Long actualAmount, String currency, String detail) {
        this.id = UUID.randomUUID();
        this.runId = runId;
        this.type = type;
        this.reference = reference;
        this.payoutId = payoutId;
        this.expectedAmount = expectedAmount;
        this.actualAmount = actualAmount;
        this.currency = currency;
        this.detail = detail;
    }

    public UUID getId() { return id; }
    public UUID getRunId() { return runId; }
    public ItemType getType() { return type; }
    public String getReference() { return reference; }
    public UUID getPayoutId() { return payoutId; }
    public Long getExpectedAmount() { return expectedAmount; }
    public Long getActualAmount() { return actualAmount; }
    public String getCurrency() { return currency; }
    public String getDetail() { return detail; }
}

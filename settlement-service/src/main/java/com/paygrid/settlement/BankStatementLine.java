package com.paygrid.settlement;

import jakarta.persistence.*;

import java.util.UUID;

/** One line of an uploaded bank statement, kept so a reconciliation run can be audited later. */
@Entity
@Table(name = "bank_statement_lines")
public class BankStatementLine {

    @Id
    private UUID id;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    /** The bank's reference for the transfer; for PayGrid payouts this is the payout id. */
    @Column(nullable = false, length = 100)
    private String reference;

    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    protected BankStatementLine() {}

    public BankStatementLine(UUID runId, int lineNo, String reference, long amount, String currency) {
        this.id = UUID.randomUUID();
        this.runId = runId;
        this.lineNo = lineNo;
        this.reference = reference;
        this.amount = amount;
        this.currency = currency;
    }

    public UUID getId() { return id; }
    public UUID getRunId() { return runId; }
    public int getLineNo() { return lineNo; }
    public String getReference() { return reference; }
    public long getAmount() { return amount; }
    public String getCurrency() { return currency; }
}

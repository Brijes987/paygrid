package com.paygrid.settlement;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRun {

    @Id
    private UUID id;

    @Column(name = "statement_file", nullable = false)
    private String statementFile;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RunStatus status = RunStatus.RUNNING;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.now();

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "lines_read", nullable = false)
    private int linesRead;

    @Column(name = "lines_skipped", nullable = false)
    private int linesSkipped;

    @Column(nullable = false)
    private int matched;

    @Column(name = "amount_mismatch", nullable = false)
    private int amountMismatch;

    @Column(name = "missing_in_bank", nullable = false)
    private int missingInBank;

    @Column(name = "unknown_in_bank", nullable = false)
    private int unknownInBank;

    @Column(name = "duplicate_in_bank", nullable = false)
    private int duplicateInBank;

    protected ReconciliationRun() {}

    public ReconciliationRun(String statementFile) {
        this.id = UUID.randomUUID();
        this.statementFile = statementFile;
    }

    public void count(ItemType type) {
        switch (type) {
            case MATCHED -> matched++;
            case AMOUNT_MISMATCH -> amountMismatch++;
            case MISSING_IN_BANK -> missingInBank++;
            case UNKNOWN_IN_BANK -> unknownInBank++;
            case DUPLICATE_IN_BANK -> duplicateInBank++;
        }
    }

    public void finish(RunStatus status, int linesRead, int linesSkipped) {
        this.status = status;
        this.linesRead = linesRead;
        this.linesSkipped = linesSkipped;
        this.finishedAt = Instant.now();
    }

    /** Anything other than a clean match needs a human to look at it. */
    public int exceptions() {
        return amountMismatch + missingInBank + unknownInBank + duplicateInBank;
    }

    public UUID getId() { return id; }
    public String getStatementFile() { return statementFile; }
    public RunStatus getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public int getLinesRead() { return linesRead; }
    public int getLinesSkipped() { return linesSkipped; }
    public int getMatched() { return matched; }
    public int getAmountMismatch() { return amountMismatch; }
    public int getMissingInBank() { return missingInBank; }
    public int getUnknownInBank() { return unknownInBank; }
    public int getDuplicateInBank() { return duplicateInBank; }
}

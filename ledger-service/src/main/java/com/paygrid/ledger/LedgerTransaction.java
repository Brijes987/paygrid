package com.paygrid.ledger;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A group of entries that were posted atomically. The unique reference makes posting idempotent. */
@Entity
@Table(name = "ledger_transactions")
public class LedgerTransaction {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 100)
    private String reference;

    private String description;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected LedgerTransaction() {}

    public LedgerTransaction(String reference, String description, String requestHash) {
        this.id = UUID.randomUUID();
        this.reference = reference;
        this.description = description;
        this.requestHash = requestHash;
    }

    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public String getDescription() { return description; }
    public String getRequestHash() { return requestHash; }
    public Instant getCreatedAt() { return createdAt; }
}

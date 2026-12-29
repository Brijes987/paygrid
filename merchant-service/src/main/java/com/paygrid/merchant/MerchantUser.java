package com.paygrid.merchant;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "merchant_users")
public class MerchantUser {

    @Id
    private UUID id;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Version
    private Long version;

    protected MerchantUser() {}

    public MerchantUser(UUID merchantId, String email, String passwordHash) {
        this.id = UUID.randomUUID();
        this.merchantId = merchantId;
        this.email = email;
        this.passwordHash = passwordHash;
    }

    public boolean isLocked(Instant now) { return lockedUntil != null && lockedUntil.isAfter(now); }

    /** Counts a wrong password. After max wrong ones in a row the account is locked for a while. */
    public void failedLogin(Instant now, int max, java.time.Duration lock) {
        failedAttempts++;
        if (failedAttempts >= max) {
            lockedUntil = now.plus(lock);
            failedAttempts = 0;
        }
    }

    public void succeeded() { failedAttempts = 0; lockedUntil = null; }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public Instant getLockedUntil() { return lockedUntil; }
}

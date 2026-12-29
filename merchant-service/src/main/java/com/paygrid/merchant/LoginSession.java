package com.paygrid.merchant;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "login_sessions")
public class LoginSession {

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected LoginSession() {}

    public LoginSession(String tokenHash, UUID userId, UUID merchantId, Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.userId = userId;
        this.merchantId = merchantId;
        this.expiresAt = expiresAt;
    }

    public UUID getMerchantId() { return merchantId; }
    public UUID getUserId() { return userId; }
    public Instant getExpiresAt() { return expiresAt; }
}

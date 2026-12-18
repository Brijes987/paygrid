package com.paygrid.merchant;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "merchants")
public class Merchant {

    public enum Status { ACTIVE, SUSPENDED }

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String email;

    /** SHA-256 hex of the API key; the plaintext key is shown exactly once at creation. */
    @Column(name = "api_key_hash", nullable = false, unique = true, length = 64)
    private String apiKeyHash;

    @Column(name = "api_key_prefix", nullable = false, length = 12)
    private String apiKeyPrefix;

    @Column(name = "webhook_url")
    private String webhookUrl;

    @Column(name = "rate_limit_per_sec", nullable = false)
    private int rateLimitPerSec = 50;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Version
    private Long version;

    protected Merchant() {}

    public Merchant(String name, String email, String apiKeyHash, String apiKeyPrefix, String webhookUrl) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.email = email;
        this.apiKeyHash = apiKeyHash;
        this.apiKeyPrefix = apiKeyPrefix;
        this.webhookUrl = webhookUrl;
    }

    public void rotateKey(String hash, String prefix) { this.apiKeyHash = hash; this.apiKeyPrefix = prefix; }
    public void suspend() { this.status = Status.SUSPENDED; }
    public void activate() { this.status = Status.ACTIVE; }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getApiKeyHash() { return apiKeyHash; }
    public String getApiKeyPrefix() { return apiKeyPrefix; }
    public String getWebhookUrl() { return webhookUrl; }
    public int getRateLimitPerSec() { return rateLimitPerSec; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}

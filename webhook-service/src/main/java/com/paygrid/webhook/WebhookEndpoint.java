package com.paygrid.webhook;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_endpoints")
public class WebhookEndpoint {

    @Id
    private UUID id;

    @Column(name = "merchant_id", nullable = false)
    private UUID merchantId;

    @Column(nullable = false, length = 500)
    private String url;

    /**
     * Signing secret. It has to be readable to compute the HMAC, so it is stored as is. In production this column
     * would be encrypted with a key from a KMS; see the ADR.
     */
    @Column(nullable = false, length = 100)
    private String secret;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected WebhookEndpoint() {}

    public WebhookEndpoint(UUID merchantId, String url, String secret) {
        this.id = UUID.randomUUID();
        this.merchantId = merchantId;
        this.url = url;
        this.secret = secret;
    }

    public void deactivate() { this.active = false; }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public String getUrl() { return url; }
    public String getSecret() { return secret; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}

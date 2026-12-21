package com.paygrid.webhook;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, UUID> {
    List<WebhookEndpoint> findByMerchantIdOrderByCreatedAtDesc(UUID merchantId);
    List<WebhookEndpoint> findByMerchantIdAndActiveTrue(UUID merchantId);
    long countByMerchantIdAndActiveTrue(UUID merchantId);
    Optional<WebhookEndpoint> findByIdAndMerchantId(UUID id, UUID merchantId);
}

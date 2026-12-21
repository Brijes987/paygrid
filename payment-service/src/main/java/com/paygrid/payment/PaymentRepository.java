package com.paygrid.payment;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByMerchantIdAndIdempotencyKey(UUID merchantId, String idempotencyKey);
    Optional<Payment> findByIdAndMerchantId(UUID id, UUID merchantId);
    Page<Payment> findByMerchantId(UUID merchantId, Pageable pageable);
    Page<Payment> findByMerchantIdAndStatus(UUID merchantId, PaymentStatus status, Pageable pageable);

    /** Fraud rules: how many payments this merchant created since the given moment. */
    long countByMerchantIdAndCreatedAtAfter(UUID merchantId, Instant since);

    /** Fraud rules: the merchant's most recent payments, excluding the one being assessed. */
    List<Payment> findTop30ByMerchantIdAndIdNotOrderByCreatedAtDesc(UUID merchantId, UUID excludedId);
}

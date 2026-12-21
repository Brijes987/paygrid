package com.paygrid.webhook;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, UUID> {

    boolean existsByEndpointIdAndEventId(UUID endpointId, UUID eventId);

    Optional<WebhookDelivery> findByIdAndMerchantId(UUID id, UUID merchantId);

    List<WebhookDelivery> findByMerchantIdOrderByCreatedAtDesc(UUID merchantId, Pageable pageable);

    List<WebhookDelivery> findByMerchantIdAndStatusOrderByCreatedAtDesc(UUID merchantId, DeliveryStatus status,
                                                                        Pageable pageable);

    /** Deliveries whose time has come and that no dispatcher currently holds. */
    @Query("select d from WebhookDelivery d where d.status = :status and d.nextAttemptAt <= :now "
            + "and (d.lockedUntil is null or d.lockedUntil < :now) order by d.nextAttemptAt asc")
    List<WebhookDelivery> findDue(@Param("status") DeliveryStatus status, @Param("now") Instant now, Pageable pageable);

    /**
     * Takes the lease on one delivery. The UPDATE only matches while nobody else holds a live lease, so when two
     * dispatcher instances race for the same row exactly one of them gets 1 back; the other gets 0 and skips it.
     */
    @Transactional
    @Modifying
    @Query("update WebhookDelivery d set d.lockedUntil = :lease where d.id = :id and d.status = :status "
            + "and (d.lockedUntil is null or d.lockedUntil < :now)")
    int claim(@Param("id") UUID id, @Param("status") DeliveryStatus status,
              @Param("now") Instant now, @Param("lease") Instant lease);
}
